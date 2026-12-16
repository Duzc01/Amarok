package deltazero.amarok.ui;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ShortcutManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import deltazero.amarok.AmarokActivity;
import deltazero.amarok.R;
import deltazero.amarok.utils.ConfigPorter.ImportResult;
import deltazero.amarok.utils.ShortcutUtil;

/**
 * 配置导入结果页。
 *
 * <p>快捷方式批量创建通过 PendingIntent 回调串行化：每次调用
 * {@link ShortcutManager#requestPinShortcut} 时传入一个 PendingIntent，
 * 系统在用户确认（或设备静默确认）后发送广播，收到广播后触发下一个，
 * 避免连续调用被节流/丢弃。
 */
@dagger.hilt.android.AndroidEntryPoint
public class ImportResultActivity extends AmarokActivity {

    public static final String EXTRA_HIDE_IMPORTED = "hide_imported";
    public static final String EXTRA_HIDE_SKIPPED  = "hide_skipped";
    public static final String EXTRA_SC_IMPORTED   = "sc_imported";
    public static final String EXTRA_SC_SKIPPED    = "sc_skipped";
    public static final String EXTRA_FILE_IMPORTED = "file_imported";
    public static final String EXTRA_FILE_SKIPPED  = "file_skipped";

    private static final String ACTION_SHORTCUT_PINNED =
            "deltazero.amarok.ACTION_SHORTCUT_PINNED";

    private BroadcastReceiver shortcutPinnedReceiver;
    private List<String> pendingShortcuts;
    private AtomicInteger shortcutIndex;
    private MaterialButton btnCreateShortcuts;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import_result);

        MaterialToolbar toolbar = findViewById(R.id.import_result_tb);
        toolbar.setNavigationOnClickListener(v -> finish());

        List<String> hideImported = getIntent().getStringArrayListExtra(EXTRA_HIDE_IMPORTED);
        List<String> hideSkipped  = getIntent().getStringArrayListExtra(EXTRA_HIDE_SKIPPED);
        List<String> scImported   = getIntent().getStringArrayListExtra(EXTRA_SC_IMPORTED);
        List<String> scSkipped    = getIntent().getStringArrayListExtra(EXTRA_SC_SKIPPED);
        List<String> fileImported = getIntent().getStringArrayListExtra(EXTRA_FILE_IMPORTED);
        List<String> fileSkipped  = getIntent().getStringArrayListExtra(EXTRA_FILE_SKIPPED);

        if (hideImported == null) hideImported = java.util.Collections.emptyList();
        if (hideSkipped  == null) hideSkipped  = java.util.Collections.emptyList();
        if (scImported   == null) scImported   = java.util.Collections.emptyList();
        if (scSkipped    == null) scSkipped    = java.util.Collections.emptyList();
        if (fileImported == null) fileImported = java.util.Collections.emptyList();
        if (fileSkipped  == null) fileSkipped  = java.util.Collections.emptyList();

        TextView tvHideResult = findViewById(R.id.import_result_tv_hide);
        TextView tvScResult   = findViewById(R.id.import_result_tv_sc);
        TextView tvFileResult = findViewById(R.id.import_result_tv_file);
        btnCreateShortcuts    = findViewById(R.id.import_result_btn_create_shortcuts);
        MaterialButton btnDone = findViewById(R.id.import_result_btn_done);

        tvHideResult.setText(buildHideText(hideImported, hideSkipped));
        tvScResult.setText(buildScText(scImported, scSkipped));
        tvFileResult.setText(buildFileText(fileImported, fileSkipped));

        pendingShortcuts = new ArrayList<>(scImported);
        shortcutIndex = new AtomicInteger(0);

        if (pendingShortcuts.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            btnCreateShortcuts.setVisibility(View.GONE);
        } else {
            btnCreateShortcuts.setVisibility(View.VISIBLE);
            btnCreateShortcuts.setOnClickListener(v -> startShortcutCreation());
        }

        btnDone.setOnClickListener(v -> finish());
    }

    // -------------------------------------------------------------------------
    // 串行快捷方式创建
    // -------------------------------------------------------------------------

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void startShortcutCreation() {
        btnCreateShortcuts.setEnabled(false);
        btnCreateShortcuts.setText(R.string.import_sc_creating);

        // 注册广播接收器：每次 pin 完成后收到通知，驱动下一个
        shortcutPinnedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                pinNextShortcut();
            }
        };
        ContextCompat.registerReceiver(
                this, shortcutPinnedReceiver,
                new IntentFilter(ACTION_SHORTCUT_PINNED),
                ContextCompat.RECEIVER_NOT_EXPORTED);

        // 触发第一个
        pinNextShortcut();
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void pinNextShortcut() {
        int idx = shortcutIndex.getAndIncrement();
        if (idx >= pendingShortcuts.size()) {
            // 全部完成
            if (shortcutPinnedReceiver != null) {
                unregisterReceiver(shortcutPinnedReceiver);
                shortcutPinnedReceiver = null;
            }
            runOnUiThread(() -> {
                btnCreateShortcuts.setText(R.string.import_sc_done);
            });
            return;
        }

        String pkg = pendingShortcuts.get(idx);
        Intent callbackIntent = new Intent(ACTION_SHORTCUT_PINNED).setPackage(getPackageName());
        PendingIntent callback = PendingIntent.getBroadcast(
                this, idx(pkg), callbackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (!ShortcutUtil.pin(this, pkg, callback.getIntentSender())) {
            btnCreateShortcuts.setText(R.string.shortcut_not_supported);
        }
    }

    /** 为每个包名生成稳定的 requestCode，避免 PendingIntent 冲突 */
    private int idx(String pkg) {
        return (pkg.hashCode() & 0x7fffffff) % 10000;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (shortcutPinnedReceiver != null) {
            try { unregisterReceiver(shortcutPinnedReceiver); } catch (Exception ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // 文本构建
    // -------------------------------------------------------------------------

    private String buildHideText(List<String> imported, List<String> skipped) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.import_hide_success, imported.size()));
        if (!imported.isEmpty()) {
            sb.append("：").append(String.join(", ", imported));
        }
        sb.append("\n");
        sb.append(getString(R.string.import_hide_skipped, skipped.size()));
        if (!skipped.isEmpty()) {
            sb.append("（").append(getString(R.string.import_not_installed)).append("）：")
              .append(String.join(", ", skipped));
        }
        return sb.toString();
    }

    private String buildScText(List<String> imported, List<String> skipped) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.import_sc_pending, imported.size()));
        sb.append("\n");
        sb.append(getString(R.string.import_sc_skipped, skipped.size()));
        if (!skipped.isEmpty()) {
            sb.append("（").append(getString(R.string.import_not_installed)).append("）：")
              .append(String.join(", ", skipped));
        }
        return sb.toString();
    }

    private String buildFileText(List<String> imported, List<String> skipped) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.import_file_success, imported.size()));
        if (!imported.isEmpty()) {
            sb.append("：").append(String.join(", ", imported));
        }
        sb.append("\n");
        sb.append(getString(R.string.import_file_skipped, skipped.size()));
        if (!skipped.isEmpty()) {
            sb.append("（").append(getString(R.string.import_not_exist)).append("）：")
              .append(String.join(", ", skipped));
        }
        return sb.toString();
    }

    public static Intent buildIntent(Context context, ImportResult result) {
        Intent intent = new Intent(context, ImportResultActivity.class);
        intent.putStringArrayListExtra(EXTRA_HIDE_IMPORTED, new ArrayList<>(result.hideImported));
        intent.putStringArrayListExtra(EXTRA_HIDE_SKIPPED,  new ArrayList<>(result.hideSkipped));
        intent.putStringArrayListExtra(EXTRA_SC_IMPORTED,   new ArrayList<>(result.scImported));
        intent.putStringArrayListExtra(EXTRA_SC_SKIPPED,    new ArrayList<>(result.scSkipped));
        intent.putStringArrayListExtra(EXTRA_FILE_IMPORTED, new ArrayList<>(result.fileImported));
        intent.putStringArrayListExtra(EXTRA_FILE_SKIPPED,  new ArrayList<>(result.fileSkipped));
        return intent;
    }
}
