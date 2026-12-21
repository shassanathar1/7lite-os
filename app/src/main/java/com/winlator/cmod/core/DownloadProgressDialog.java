package com.winlator.cmod.core;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.winlator.cmod.R;
import com.winlator.cmod.math.Mathf;

public class DownloadProgressDialog {
    private final Activity activity;
    private Dialog dialog;

    public DownloadProgressDialog(Activity activity) {
        this.activity = activity;
    }

    private void create() {
        if (dialog != null) return;

        dialog = new Dialog(
                activity,
                android.R.style.Theme_Translucent_NoTitleBar_Fullscreen
        );

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setContentView(R.layout.download_progress_dialog);

        Window window = dialog.getWindow();

        if (window != null) {
            window.clearFlags(
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            );
            window.clearFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            );
        }
    }

    public void show() {
        show(null);
    }

    public void show(int textResId) {
        show(textResId, null);
    }

    public void show(Runnable onCancelCallback) {
        show(0, onCancelCallback);
    }

    public void show(
            int textResId,
            final Runnable onCancelCallback
    ) {
        activity.runOnUiThread(() -> {
            if (isShowing()) return;

            close();

            if (dialog == null) create();

            if (textResId > 0) {
                TextView status = dialog.findViewById(R.id.TextView);
                status.setText(textResId);
            }

            setProgressOnUiThread(0);

            if (onCancelCallback != null) {
                dialog.findViewById(R.id.BTCancel)
                        .setOnClickListener(v -> onCancelCallback.run());

                dialog.findViewById(R.id.LLBottomBar)
                        .setVisibility(View.VISIBLE);
            }

            dialog.show();
        });
    }

    public void setProgress(int progress) {
        activity.runOnUiThread(() ->
                setProgressOnUiThread(progress)
        );
    }

    private void setProgressOnUiThread(int progress) {
        if (dialog == null) return;

        progress = Mathf.clamp(progress, 0, 100);

        CircularProgressIndicator indicator =
                dialog.findViewById(R.id.CircularProgressIndicator);

        TextView percentage =
                dialog.findViewById(R.id.TVProgress);

        if (indicator != null) {
            indicator.setProgress(progress);
        }

        if (percentage != null) {
            percentage.setText(progress + "%");
        }
    }

    public void setStatus(String status) {
        activity.runOnUiThread(() -> {
            if (dialog == null) return;

            TextView view = dialog.findViewById(R.id.TextView);

            if (view != null) {
                view.setText(status);
            }
        });
    }

    public void setFileName(String fileName) {
        activity.runOnUiThread(() -> {
            if (dialog == null) return;

            TextView view =
                    dialog.findViewById(R.id.TVFileName);

            if (view != null) {
                view.setText(fileName);
            }
        });
    }

    public void setDetails(String details) {
        activity.runOnUiThread(() -> {
            if (dialog == null) return;

            TextView view =
                    dialog.findViewById(R.id.TVDetails);

            if (view != null) {
                view.setText(details);
            }
        });
    }

    public void close() {
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Exception ignored) {
        }
    }

    public boolean closeOnUiThread() {
        activity.runOnUiThread(this::close);
        return true;
    }

    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }
}
