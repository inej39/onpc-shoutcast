/*
 * Enhanced Music Controller
 * Radio stations extension: starts an internet radio stream on the receiver via UPnP/DLNA.
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
 * even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details. You should have received a copy of the GNU General
 * Public License along with this program.
 */

package com.mkulesh.onpc.fragments;

import android.os.SystemClock;
import android.widget.Toast;

import com.mkulesh.onpc.MainActivity;
import com.mkulesh.onpc.R;
import com.mkulesh.onpc.config.CfgAppSettings;
import com.mkulesh.onpc.iscp.State;
import com.mkulesh.onpc.iscp.UpnpRenderer;
import com.mkulesh.onpc.iscp.messages.InputSelectorMsg;
import com.mkulesh.onpc.iscp.messages.PlayStatusMsg;
import com.mkulesh.onpc.iscp.messages.PowerStatusMsg;
import com.mkulesh.onpc.utils.Logging;

import java.io.IOException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class RadioPlayer
{
    private static final long GRACE_MS = 30000;

    private static volatile String nowPlaying = null;
    private static volatile long startedAt = 0;

    private RadioPlayer()
    {
        // utility class
    }

    /**
     * Name of the station started from this app, if the receiver is still playing it.
     */
    @Nullable
    public static String getStationFor(@NonNull final State state)
    {
        final String name = nowPlaying;
        if (name == null)
        {
            return null;
        }
        if (SystemClock.elapsedRealtime() - startedAt < GRACE_MS)
        {
            return name;
        }
        final boolean net = state.inputType == InputSelectorMsg.InputType.NET
                || state.inputType == InputSelectorMsg.InputType.DCP_NET;
        if (!state.isOn() || !net || state.playStatus == PlayStatusMsg.PlayStatus.STOP)
        {
            nowPlaying = null;
            return null;
        }
        return name;
    }

    public static void play(@NonNull final MainActivity activity, final String name, final String url)
    {
        if (!activity.isConnected())
        {
            Toast.makeText(activity, R.string.radio_not_connected, Toast.LENGTH_SHORT).show();
            return;
        }
        final State state = activity.getStateManager().getState();
        final String host = state.getHost();
        final boolean wasOn = state.isOn();
        if (!wasOn)
        {
            // wake the receiver up via eISCP; the stream is sent via UPnP once it is booted
            activity.getStateManager().sendMessage(
                    new PowerStatusMsg(state.getActiveZone(), PowerStatusMsg.PowerStatus.ON));
        }
        nowPlaying = name;
        startedAt = SystemClock.elapsedRealtime();
        Toast.makeText(activity, activity.getString(R.string.radio_playing, name), Toast.LENGTH_SHORT).show();
        if (activity.getConfiguration().isAutoSwitchToMain())
        {
            activity.setOpenedTab(CfgAppSettings.Tabs.LISTEN);
        }
        new Thread(() ->
        {
            final int attempts = wasOn ? 1 : 8;
            IOException last = null;
            for (int i = 0; i < attempts; i++)
            {
                try
                {
                    if (i > 0)
                    {
                        Thread.sleep(2000);
                    }
                    UpnpRenderer.play(host, url, name);
                    return;
                }
                catch (IOException e)
                {
                    last = e;
                }
                catch (InterruptedException e)
                {
                    return;
                }
            }
            nowPlaying = null;
            final String msg = last != null ? last.getMessage() : "";
            Logging.info(RadioPlayer.class, "Radio playback failed: " + msg);
            activity.runOnUiThread(() ->
                    Toast.makeText(activity, activity.getString(R.string.radio_error, msg), Toast.LENGTH_LONG).show());
        }).start();
    }
}
