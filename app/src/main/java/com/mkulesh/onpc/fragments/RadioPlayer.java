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
import com.mkulesh.onpc.config.CfgRadioStations;
import com.mkulesh.onpc.iscp.State;
import com.mkulesh.onpc.iscp.UpnpRenderer;
import com.mkulesh.onpc.iscp.messages.InputSelectorMsg;
import com.mkulesh.onpc.iscp.messages.PlayStatusMsg;
import com.mkulesh.onpc.iscp.messages.PowerStatusMsg;
import com.mkulesh.onpc.utils.Logging;
import com.mkulesh.onpc.utils.Utils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public final class RadioPlayer
{
    private static final long GRACE_MS = 30000;

    private static volatile String nowPlaying = null;
    private static volatile String nowPlayingUrl = null;
    private static volatile long startedAt = 0;
    private static volatile long lastLookup = 0;
    private static volatile long lastVerify = 0;
    // set when something else was started: the station is then never guessed again via UPnP
    private static volatile boolean lookupBlocked = false;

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
        if (startedAt != 0 && SystemClock.elapsedRealtime() - startedAt < GRACE_MS)
        {
            return name;
        }
        final boolean net = state.inputType == InputSelectorMsg.InputType.NET
                || state.inputType == InputSelectorMsg.InputType.DCP_NET;
        if (!state.isOn() || !net || state.playStatus == PlayStatusMsg.PlayStatus.STOP || hasDuration(state))
        {
            nowPlaying = null;
            nowPlayingUrl = null;
            return null;
        }
        return name;
    }

    /**
     * A live radio stream has no duration, while a file from NAS or USB always has one.
     */
    private static boolean hasDuration(@NonNull final State state)
    {
        return Utils.timeToSeconds(state.maxTime) > 0;
    }

    @Nullable
    public static String getStationUrl()
    {
        return nowPlayingUrl;
    }

    /**
     * The user (or the receiver) started something else: forget the station.
     */
    public static void clear()
    {
        nowPlaying = null;
        nowPlayingUrl = null;
        lookupBlocked = true;
    }

    private static String hostOf(final String url)
    {
        try
        {
            return new java.net.URL(url).getHost();
        }
        catch (java.net.MalformedURLException e)
        {
            return "";
        }
    }

    /**
     * Checks via UPnP that the receiver still plays the station started from this app; otherwise
     * (USB, NAS, another source) the station name and logo are removed from the main screen.
     */
    public static void verify(@NonNull final MainActivity activity, @NonNull final State state, final boolean force)
    {
        final String url = nowPlayingUrl;
        if (nowPlaying == null || url == null)
        {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        if (startedAt != 0 && now - startedAt < GRACE_MS)
        {
            return;
        }
        if (!force && now - lastVerify < 20000)
        {
            return;
        }
        lastVerify = now;
        final String host = state.getHost();
        new Thread(() ->
        {
            try
            {
                final String[] r = UpnpRenderer.query(host);
                final boolean playing = "PLAYING".equalsIgnoreCase(r[0]) || "TRANSITIONING".equalsIgnoreCase(r[0]);
                final boolean ours = playing && (r[1].isEmpty() || sameStream(url, r[1])
                        || hostOf(url).equalsIgnoreCase(hostOf(r[1])));
                if (!ours && url.equals(nowPlayingUrl))
                {
                    clear();
                    activity.runOnUiThread(() ->
                    {
                        if (activity.isConnected())
                        {
                            activity.onStateChanged(activity.getStateManager().getState(), null);
                        }
                    });
                }
            }
            catch (IOException e)
            {
                Logging.info(RadioPlayer.class, "Radio verify failed: " + e.getMessage());
            }
        }).start();
    }

    private static boolean sameStream(final String a, final String b)
    {
        return normalize(a).equalsIgnoreCase(normalize(b));
    }

    private static String normalize(final String url)
    {
        String s = url == null ? "" : url.trim();
        while (s.endsWith(";") || s.endsWith("/"))
        {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /**
     * Asks the receiver (UPnP) what it is playing and recognizes one of the saved stations by its URL.
     * It keeps the station name visible after the app was restarted.
     */
    public static void lookupStation(@NonNull final MainActivity activity, @NonNull final State state)
    {
        final boolean net = state.inputType == InputSelectorMsg.InputType.NET
                || state.inputType == InputSelectorMsg.InputType.DCP_NET;
        if (lookupBlocked || nowPlaying != null || !state.isOn() || !net || hasDuration(state))
        {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        if (now - lastLookup < 15000)
        {
            return;
        }
        lastLookup = now;
        final List<CfgRadioStations.Station> stations =
                new ArrayList<>(activity.getConfiguration().radioStations.getStations());
        if (stations.isEmpty())
        {
            return;
        }
        final String host = state.getHost();
        new Thread(() ->
        {
            try
            {
                final String[] r = UpnpRenderer.query(host);
                if (!"PLAYING".equalsIgnoreCase(r[0]) && !"TRANSITIONING".equalsIgnoreCase(r[0]))
                {
                    return;
                }
                for (CfgRadioStations.Station s : stations)
                {
                    if (sameStream(s.url, r[1]))
                    {
                        if (nowPlaying == null)
                        {
                            nowPlaying = s.name;
                            nowPlayingUrl = s.url;
                            startedAt = 0;
                            activity.runOnUiThread(() ->
                            {
                                if (activity.isConnected())
                                {
                                    activity.onStateChanged(activity.getStateManager().getState(), null);
                                }
                            });
                        }
                        return;
                    }
                }
            }
            catch (IOException e)
            {
                Logging.info(RadioPlayer.class, "Radio lookup failed: " + e.getMessage());
            }
        }).start();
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
        lookupBlocked = false;
        nowPlaying = name;
        nowPlayingUrl = url;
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
            nowPlayingUrl = null;
            final String msg = last != null ? last.getMessage() : "";
            Logging.info(RadioPlayer.class, "Radio playback failed: " + msg);
            activity.runOnUiThread(() ->
                    Toast.makeText(activity, activity.getString(R.string.radio_error, msg), Toast.LENGTH_LONG).show());
        }).start();
    }
}
