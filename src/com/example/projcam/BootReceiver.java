package com.example.projcam;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 重启后补排一次周期任务（JobScheduler 本身也会持久化） */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        if (AutoBackup.isEnabled(c)) AutoBackup.schedule(c);
    }
}
