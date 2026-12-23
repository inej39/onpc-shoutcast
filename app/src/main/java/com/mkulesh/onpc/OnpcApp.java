package com.mkulesh.onpc;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;

import androidx.multidex.MultiDexApplication;

/**
 * Saves the stack trace of an uncaught exception so that MainActivity can show it on the next start.
 */
public class OnpcApp extends MultiDexApplication
{
    @Override
    public void onCreate()
    {
        super.onCreate();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) ->
        {
            try
            {
                final StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                try (FileWriter w = new FileWriter(new File(getFilesDir(), "crash.txt")))
                {
                    w.write(sw.toString());
                }
            }
            catch (Throwable ignored)
            {
                // nothing to do
            }
            if (prev != null)
            {
                prev.uncaughtException(thread, e);
            }
        });
    }
}
