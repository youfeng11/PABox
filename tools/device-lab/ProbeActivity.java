package com.youfeng.pabox.lab;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/** Optional foreground for devices that suspend laboratory instrumentation. */
public final class ProbeActivity extends Activity {
    private TextView progress;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progress = new TextView(this);
        progress.setGravity(Gravity.CENTER);
        progress.setTextSize(18);
        progress.setText("PABox Lab\nHusk · 正在准备独立测试环境");
        setContentView(progress);
    }

    void running() {
        runOnUiThread(() -> progress.setText("PABox Lab\nHusk · 正在验证 X11、Box64 和 Steam 运行库"));
    }
}
