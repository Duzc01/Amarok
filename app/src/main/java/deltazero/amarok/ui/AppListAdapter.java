package deltazero.amarok.ui;

import static deltazero.amarok.utils.AppInfoUtil.AppInfo;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.checkbox.MaterialCheckBox;

import deltazero.amarok.PrefMgr;
import deltazero.amarok.R;

public class AppListAdapter extends ListAdapter<AppInfo, AppListAdapter.AppListHolder> {

    public interface OnAppToggleListener {
        void onAppToggled(AppInfo app);
        void onDialCodeClicked(AppInfo app);
        void onShortcutToggled(AppInfo app, boolean create);
    }

    private final OnAppToggleListener listener;

    public AppListAdapter(OnAppToggleListener listener) {
        super(new DiffUtil.ItemCallback<>() {
            @Override
            public boolean areItemsTheSame(@NonNull AppInfo oldItem, @NonNull AppInfo newItem) {
                return oldItem.packageName().equals(newItem.packageName());
            }

            @Override
            public boolean areContentsTheSame(@NonNull AppInfo oldItem, @NonNull AppInfo newItem) {
                return oldItem.packageName().equals(newItem.packageName()) && oldItem.label().equals(newItem.label());
            }
        });
        this.listener = listener;
    }

    @NonNull
    @Override
    public AppListHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_hideapps, parent, false);
        return new AppListHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull AppListHolder holder, int position) {
        AppInfo app = getCurrentList().get(position);
        holder.bind(app, listener);
    }

    public static class AppListHolder extends RecyclerView.ViewHolder {
        private final TextView tvAppName;
        private final TextView tvPkgName;
        private final MaterialCheckBox cbIsHidden;
        private final ImageView ivAppIcon;
        private final LinearLayout llShortcut;
        private final MaterialCheckBox cbShortcut;
        private final TextView dialCode;

        AppListHolder(View view) {
            super(view);
            tvAppName = view.findViewById(R.id.hideapp_tv_appname);
            tvPkgName = view.findViewById(R.id.hideapp_tv_pkgname);
            cbIsHidden = view.findViewById(R.id.hideapp_cb_ishidden);
            ivAppIcon = view.findViewById(R.id.hideapp_iv_appicon);
            llShortcut = view.findViewById(R.id.hideapp_ll_shortcut);
            dialCode = view.findViewById(R.id.hideapp_dial_code);
            cbShortcut = view.findViewById(R.id.hideapp_cb_shortcut);
        }

        void bind(AppInfo app, OnAppToggleListener listener) {
            tvAppName.setText(app.label());
            tvPkgName.setText(app.packageName());
            ivAppIcon.setImageDrawable(app.icon());

            boolean isHidden = PrefMgr.getHideApps().contains(app.packageName());
            boolean hasShortcut = PrefMgr.getShortcutApps().contains(app.packageName());

            dialCode.setText(PrefMgr.getDialCodeTag(app.packageName()) == null
                    ? R.string.dial_code_set : R.string.dial_code_edit);
            dialCode.setOnClickListener(v -> listener.onDialCodeClicked(app));

            cbIsHidden.setChecked(isHidden);

            // 只有已隐藏时显示快捷方式行（第一行高度固定，不受影响）
            llShortcut.setVisibility(isHidden ? View.VISIBLE : View.GONE);

            cbShortcut.setChecked(hasShortcut);

            cbIsHidden.setOnClickListener(v -> {
                listener.onAppToggled(app);
                bind(app, listener);
            });
            cbShortcut.setOnClickListener(v -> listener.onShortcutToggled(app, cbShortcut.isChecked()));
        }
    }
}
