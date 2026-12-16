package deltazero.amarok.receivers;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.telephony.TelephonyManager;

import deltazero.amarok.PrefMgr;
import deltazero.amarok.ui.DialerLaunchActivity;
import deltazero.amarok.ui.MainActivity;
import deltazero.amarok.utils.DialCodeKey;
import deltazero.amarok.utils.DialCodes;

public class DialerReceiver extends BroadcastReceiver {
    private static final DialCodes launches = new DialCodes();

    @Override
    public void onReceive(Context context, Intent intent) {
        // Android versions before Q do not protect the newer broadcast action.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && TelephonyManager.ACTION_SECRET_CODE.equals(intent.getAction())) return;
        String code = DialCodes.parse(intent.getAction(), intent.getDataString());
        if (code == null) return;

        Intent launch;
        String target;
        if (DialCodes.AMAROK.equals(code)) {
            target = context.getPackageName();
            launch = new Intent(context, MainActivity.class);
        } else {
            if (context.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
            String tag = DialCodeKey.tag(code, false);
            target = DialCodes.findTarget(tag, PrefMgr.getHideApps(), PrefMgr::getDialCodeTag);
            if (target == null) return;
            // Start the private activity while the system broadcast still permits it.
            // Never take a package name from the incoming intent or forward the dialed digits.
            launch = new Intent(context, DialerLaunchActivity.class)
                    .putExtra(DialerLaunchActivity.EXTRA_TAG, tag);
        }
        if (launches.shouldLaunch(target, SystemClock.elapsedRealtime()))
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
