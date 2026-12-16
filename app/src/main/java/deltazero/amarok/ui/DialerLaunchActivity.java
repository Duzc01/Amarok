package deltazero.amarok.ui;

import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import deltazero.amarok.AmarokActivity;
import deltazero.amarok.Hider;
import deltazero.amarok.PrefMgr;
import deltazero.amarok.R;
import deltazero.amarok.utils.DialCodes;
import deltazero.amarok.utils.SecurityUtil;

/** Keep a foreground activity through authentication and asynchronous single-app unhide. */
public class DialerLaunchActivity extends AmarokActivity {
    public static final String EXTRA_TAG = "dial_code_tag";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean started;
    private String newlyRevealed;

    @Override
    protected void onResume() {
        super.onResume(); // AmarokActivity presents the disguise and app lock when enabled.
        if (started || SecurityUtil.isDisguiseNeeded() || SecurityUtil.isUnlockRequired()) return;
        String tag = getIntent().getStringExtra(EXTRA_TAG);
        String pkg = DialCodes.findTarget(tag, PrefMgr.getHideApps(), PrefMgr::getDialCodeTag);
        if (pkg == null || getSystemService(KeyguardManager.class).isKeyguardLocked()
                || Hider.getState() == Hider.State.PROCESSING) {
            finish();
            return;
        }
        started = true;
        if (Hider.getState() == Hider.State.VISIBLE) {
            launch(pkg, 0);
        } else {
            boolean alreadyVisible = PrefMgr.getTempUnhiddenApps().contains(pkg);
            Hider.unhideOneWithCallback(this, pkg, () -> {
                if (!alreadyVisible) newlyRevealed = pkg;
                launch(pkg, 10);
            }, this::finish);
        }
    }

    private void launch(String pkg, int retries) {
        if (isFinishing() || isDestroyed()) {
            restoreIfNeeded();
            return;
        }
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()
                || SecurityUtil.isUnlockRequired() || SecurityUtil.isDisguiseNeeded()
                || !getIntent().getStringExtra(EXTRA_TAG).equals(PrefMgr.getDialCodeTag(pkg))) {
            finish();
            return;
        }
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        // Root mode queues shell commands, so package visibility can lag the callback.
        if (intent == null && retries > 0) {
            handler.postDelayed(() -> launch(pkg, retries - 1), 150);
            return;
        }
        try {
            if (intent == null) throw new ActivityNotFoundException();
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            newlyRevealed = null;
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.dial_code_launch_error, Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    private void restoreIfNeeded() {
        if (newlyRevealed != null && !isChangingConfigurations()) {
            Hider.rehideAfterFailedLaunch(getApplicationContext(), newlyRevealed);
            newlyRevealed = null;
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        restoreIfNeeded();
        super.onDestroy();
    }
}
