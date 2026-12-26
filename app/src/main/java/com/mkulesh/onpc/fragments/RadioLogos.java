/*
 * Enhanced Music Controller
 * Radio stations extension: station logos (explicit URL or an automatic lookup in radio-browser.info).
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

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.mkulesh.onpc.MainActivity;
import com.mkulesh.onpc.config.CfgRadioStations;
import com.mkulesh.onpc.utils.Logging;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

final class RadioLogos
{
    private static final String[] API_SERVERS = { "de1", "de2", "nl1", "at1" };
    private static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SIDE = 1024;

    private static final Map<Integer, Bitmap> cache = new ConcurrentHashMap<>();
    private static final Set<Integer> requested = Collections.synchronizedSet(new HashSet<>());

    private RadioLogos()
    {
        // utility class
    }

    @Nullable
    static Bitmap get(@NonNull final CfgRadioStations.Station station)
    {
        return cache.get(station.id);
    }

    /**
     * Forget the loaded logo (e.g. after the station was edited) so that it is loaded again.
     */
    static void invalidate(@NonNull final CfgRadioStations.Station station)
    {
        cache.remove(station.id);
        requested.remove(station.id);
    }

    /**
     * Loads the logo in background (once per session and station). If the station has no logo URL,
     * it is searched in radio-browser.info and saved with the station.
     */
    static void request(@NonNull final MainActivity activity,
                        @NonNull final CfgRadioStations.Station station,
                        @NonNull final Runnable onLoaded)
    {
        if (cache.containsKey(station.id) || !requested.add(station.id))
        {
            return;
        }
        final CfgRadioStations cfg = activity.getConfiguration().radioStations;
        final String name = station.name;
        final String url = station.url;
        final String knownLogo = station.logo == null ? "" : station.logo;
        new Thread(() ->
        {
            try
            {
                String logo = knownLogo;
                if (logo.isEmpty())
                {
                    logo = findLogo(name, url);
                    if (!logo.isEmpty())
                    {
                        final String found = logo;
                        activity.runOnUiThread(() -> cfg.setLogo(station, found));
                    }
                }
                if (logo.isEmpty())
                {
                    return;
                }
                final Bitmap bitmap = downloadBitmap(logo);
                if (bitmap != null)
                {
                    cache.put(station.id, bitmap);
                    activity.runOnUiThread(onLoaded);
                }
            }
            catch (Exception e)
            {
                Logging.info(RadioLogos.class, "Radio logo failed: " + e.getMessage());
            }
        }).start();
    }

    private static String findLogo(final String name, final String streamUrl)
    {
        final String byUrl = "byurl?url=" + encode(streamUrl);
        String logo = firstFavicon(queryApi(byUrl), null);
        if (logo.isEmpty())
        {
            final String search = "search?limit=10&hidebroken=true&order=votes&reverse=true&name=" + encode(name);
            logo = firstFavicon(queryApi(search), name);
        }
        return logo;
    }

    private static String encode(final String s)
    {
        try
        {
            return URLEncoder.encode(s, "UTF-8");
        }
        catch (IOException e)
        {
            return s;
        }
    }

    private static String queryApi(final String path)
    {
        for (String server : API_SERVERS)
        {
            try
            {
                final byte[] data = download("https://" + server + ".api.radio-browser.info/json/stations/" + path, 512 * 1024);
                return new String(data, StandardCharsets.UTF_8);
            }
            catch (IOException e)
            {
                Logging.info(RadioLogos.class, "radio-browser " + server + ": " + e.getMessage());
            }
        }
        return "[]";
    }

    private static String firstFavicon(final String json, @Nullable final String preferredName)
    {
        try
        {
            final JSONArray arr = new JSONArray(json);
            String fallback = "";
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject o = arr.getJSONObject(i);
                final String favicon = o.optString("favicon", "").trim();
                if (!favicon.toLowerCase().startsWith("http"))
                {
                    continue;
                }
                if (preferredName == null || preferredName.equalsIgnoreCase(o.optString("name", "").trim()))
                {
                    return favicon;
                }
                if (fallback.isEmpty())
                {
                    fallback = favicon;
                }
            }
            return fallback;
        }
        catch (Exception e)
        {
            return "";
        }
    }

    @Nullable
    private static Bitmap downloadBitmap(final String url) throws IOException
    {
        final byte[] data = download(url, MAX_IMAGE_BYTES);
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int sample = 1;
        while (bounds.outWidth / sample > MAX_SIDE || bounds.outHeight / sample > MAX_SIDE)
        {
            sample *= 2;
        }
        final BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opt);
    }

    /**
     * GET with manual redirect handling (http to https redirects are not followed automatically).
     */
    private static byte[] download(final String address, final int maxBytes) throws IOException
    {
        String current = address;
        for (int redirects = 0; redirects < 5; redirects++)
        {
            final HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            try
            {
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", "onpc-radio/1.0");
                final int code = c.getResponseCode();
                if (code >= 300 && code < 400)
                {
                    final String location = c.getHeaderField("Location");
                    if (location == null)
                    {
                        throw new IOException("Redirect without location");
                    }
                    current = new URL(new URL(current), location).toString();
                    continue;
                }
                if (code != 200)
                {
                    throw new IOException("HTTP " + code);
                }
                try (InputStream in = c.getInputStream())
                {
                    final ByteArrayOutputStream out = new ByteArrayOutputStream();
                    final byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0)
                    {
                        out.write(buf, 0, n);
                        if (out.size() > maxBytes)
                        {
                            throw new IOException("Response too large");
                        }
                    }
                    return out.toByteArray();
                }
            }
            finally
            {
                c.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }
}
