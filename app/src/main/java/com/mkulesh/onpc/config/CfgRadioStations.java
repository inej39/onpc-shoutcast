/*
 * Enhanced Music Controller
 * Radio stations extension: stores internet radio URLs in the application preferences.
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

package com.mkulesh.onpc.config;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class CfgRadioStations
{
    private static final String RADIO_STATIONS = "radio_stations_json";

    public static class Station
    {
        public final int id;
        public String name;
        public String url;
        public String logo;

        Station(int id, String name, String url, String logo)
        {
            this.id = id;
            this.name = name;
            this.url = url;
            this.logo = logo == null ? "" : logo;
        }
    }

    private SharedPreferences preferences;
    private final List<Station> stations = new ArrayList<>();

    void setPreferences(SharedPreferences preferences)
    {
        this.preferences = preferences;
    }

    void read()
    {
        stations.clear();
        try
        {
            final JSONArray arr = new JSONArray(preferences.getString(RADIO_STATIONS, "[]"));
            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject o = arr.getJSONObject(i);
                stations.add(new Station(o.getInt("id"), o.getString("name"), o.getString("url"), o.optString("logo", "")));
            }
        }
        catch (Exception e)
        {
            stations.clear();
        }
    }

    private void save()
    {
        final JSONArray arr = new JSONArray();
        try
        {
            for (Station s : stations)
            {
                final JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                o.put("url", s.url);
                o.put("logo", s.logo);
                arr.put(o);
            }
        }
        catch (Exception e)
        {
            return;
        }
        preferences.edit().putString(RADIO_STATIONS, arr.toString()).apply();
    }

    @NonNull
    public List<Station> getStations()
    {
        return stations;
    }

    private int nextId()
    {
        int max = 0;
        for (Station s : stations)
        {
            max = Math.max(max, s.id);
        }
        return max + 1;
    }

    public void add(final String name, final String url, final String logo)
    {
        stations.add(new Station(nextId(), name, url, logo));
        save();
    }

    public void update(final Station s, final String name, final String url, final String logo)
    {
        s.name = name;
        s.url = url;
        s.logo = logo == null ? "" : logo;
        save();
    }

    public void setLogo(final Station s, final String logo)
    {
        s.logo = logo == null ? "" : logo;
        save();
    }

    @Nullable
    public Station findByUrl(@Nullable final String url)
    {
        if (url == null)
        {
            return null;
        }
        for (Station s : stations)
        {
            if (normalize(s.url).equalsIgnoreCase(normalize(url)))
            {
                return s;
            }
        }
        return null;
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

    public void move(final int from, final int to)
    {
        if (from != to && from >= 0 && to >= 0 && from < stations.size() && to < stations.size())
        {
            stations.add(to, stations.remove(from));
            save();
        }
    }

    public void delete(final Station s)
    {
        stations.remove(s);
        save();
    }

    /**
     * One station per line: "name | url". Lines with a bare URL are accepted on import.
     */
    @NonNull
    public String exportToText()
    {
        final StringBuilder sb = new StringBuilder();
        for (Station s : stations)
        {
            sb.append(s.name).append(" | ").append(s.url).append('\n');
        }
        return sb.toString();
    }

    /**
     * @return number of imported stations; already known URLs are skipped
     */
    public int importFromText(final String text)
    {
        int count = 0;
        if (text == null)
        {
            return 0;
        }
        for (String raw : text.split("\\r?\\n"))
        {
            final String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#"))
            {
                continue;
            }
            String name;
            String url;
            final int sep = line.lastIndexOf('|');
            if (sep > 0)
            {
                name = line.substring(0, sep).trim();
                url = line.substring(sep + 1).trim();
            }
            else
            {
                url = line;
                name = line.replaceFirst("^https?://", "").replaceFirst("[/:?;].*$", "");
            }
            if (!url.toLowerCase().startsWith("http://") && !url.toLowerCase().startsWith("https://"))
            {
                continue;
            }
            if (name.isEmpty())
            {
                name = url;
            }
            boolean known = false;
            for (Station s : stations)
            {
                if (s.url.equals(url))
                {
                    known = true;
                    break;
                }
            }
            if (!known)
            {
                stations.add(new Station(nextId(), name, url, ""));
                count++;
            }
        }
        if (count > 0)
        {
            save();
        }
        return count;
    }
}
