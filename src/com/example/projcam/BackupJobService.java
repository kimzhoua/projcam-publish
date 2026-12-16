package com.example.projcam;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** 周期任务到点后在后台打包，不弹界面 */
public class BackupJobService extends JobService {

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AutoBackup.runNow(BackupJobService.this);
                } catch (Throwable ignored) {
                }
                jobFinished(params, false);
            }
        }, "auto-backup").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
