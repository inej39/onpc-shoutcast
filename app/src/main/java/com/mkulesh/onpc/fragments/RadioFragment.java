/*
 * Enhanced Music Controller
 * Radio stations extension: list of internet radio URLs played by the receiver itself via UPnP/DLNA.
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

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.ContextMenu;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.mkulesh.onpc.R;
import com.mkulesh.onpc.config.CfgAppSettings;
import com.mkulesh.onpc.config.CfgRadioStations;
import com.mkulesh.onpc.iscp.State;
import com.mkulesh.onpc.iscp.UpnpRenderer;
import com.mkulesh.onpc.iscp.messages.PowerStatusMsg;
import com.mkulesh.onpc.utils.Logging;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;

import androidx.appcompat.app.AlertDialog;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class RadioFragment extends BaseFragment
{
    private ListView listView;
    private StationAdapter adapter;
    private CfgRadioStations.Station selectedItem = null;

    public RadioFragment()
    {
        // Empty constructor required for fragment subclasses
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState)
    {
        initializeFragment(inflater, container, R.layout.radio_fragment, CfgAppSettings.Tabs.RADIO);
        listView = rootView.findViewById(R.id.radio_list);
        adapter = new StationAdapter(activity);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, pos, id) ->
        {
            final CfgRadioStations.Station s = adapter.getItem(pos);
            if (s != null)
            {
                play(s);
            }
        });
        registerForContextMenu(listView);

        rootView.findViewById(R.id.radio_add).setOnClickListener(v -> showEditDialog(null));
        rootView.findViewById(R.id.radio_import).setOnClickListener(v -> importFromClipboard());
        rootView.findViewById(R.id.radio_export).setOnClickListener(v -> exportToClipboard());

        updateContent();
        return rootView;
    }

    @Override
    protected void updateStandbyView(@Nullable final State state)
    {
        updateList();
    }

    @Override
    protected void updateActiveView(@NonNull final State state, @NonNull final HashSet<State.ChangeType> eventChanges)
    {
        // The list does not depend on the receiver state; refresh only on full update
        if (eventChanges.size() == State.ChangeType.values().length)
        {
            updateList();
        }
    }

    private void updateList()
    {
        final List<CfgRadioStations.Station> stations = activity.getConfiguration().radioStations.getStations();
        adapter.clear();
        adapter.addAll(stations);
        adapter.notifyDataSetChanged();
        final TextView howto = rootView.findViewById(R.id.radio_howto);
        howto.setVisibility(stations.isEmpty() ? View.VISIBLE : View.GONE);
        listView.setVisibility(stations.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void play(final CfgRadioStations.Station station)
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
        final String name = station.name;
        final String url = station.url;
        Toast.makeText(activity, getString(R.string.radio_playing, name), Toast.LENGTH_SHORT).show();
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
            final String msg = last != null ? last.getMessage() : "";
            Logging.info(this, "Radio playback failed: " + msg);
            activity.runOnUiThread(() ->
                    Toast.makeText(activity, getString(R.string.radio_error, msg), Toast.LENGTH_LONG).show());
        }).start();
    }

    private void showEditDialog(@Nullable final CfgRadioStations.Station station)
    {
        final LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        final int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText name = new EditText(activity);
        name.setHint(R.string.radio_name_hint);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        final EditText url = new EditText(activity);
        url.setHint(R.string.radio_url_hint);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (station != null)
        {
            name.setText(station.name);
            url.setText(station.url);
        }
        box.addView(name);
        box.addView(url);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v ->
        {
            final String u = url.getText().toString().trim();
            String n = name.getText().toString().trim();
            final String lower = u.toLowerCase();
            if (!lower.startsWith("http://") && !lower.startsWith("https://"))
            {
                Toast.makeText(activity, R.string.radio_invalid_url, Toast.LENGTH_SHORT).show();
                return;
            }
            if (n.isEmpty())
            {
                n = u;
            }
            final CfgRadioStations cfg = activity.getConfiguration().radioStations;
            if (station == null)
            {
                cfg.add(n, u);
            }
            else
            {
                cfg.update(station, n, u);
            }
            dialog.dismiss();
            updateList();
        }));
        dialog.show();
    }

    private void importFromClipboard()
    {
        try
        {
            final ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            final ClipData clip = cm != null ? cm.getPrimaryClip() : null;
            if (clip != null && clip.getItemCount() > 0)
            {
                final CharSequence text = clip.getItemAt(0).coerceToText(activity);
                final int n = activity.getConfiguration().radioStations.importFromText(text.toString());
                Toast.makeText(activity, getString(R.string.radio_imported, n), Toast.LENGTH_SHORT).show();
                updateList();
            }
        }
        catch (Exception e)
        {
            Logging.info(this, "Radio import failed: " + e.getMessage());
        }
    }

    private void exportToClipboard()
    {
        try
        {
            final ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null)
            {
                cm.setPrimaryClip(ClipData.newPlainText("com.mkulesh.onpc.radio",
                        activity.getConfiguration().radioStations.exportToText()));
                Toast.makeText(activity, R.string.radio_exported, Toast.LENGTH_SHORT).show();
            }
        }
        catch (Exception e)
        {
            Logging.info(this, "Radio export failed: " + e.getMessage());
        }
    }

    @Override
    public void onCreateContextMenu(@NonNull ContextMenu menu, @NonNull View v, ContextMenu.ContextMenuInfo menuInfo)
    {
        final AdapterView.AdapterContextMenuInfo acmi = (AdapterView.AdapterContextMenuInfo) menuInfo;
        selectedItem = adapter.getItem(acmi.position);
        if (selectedItem != null)
        {
            activity.getMenuInflater().inflate(R.menu.radio_context_menu, menu);
        }
    }

    @SuppressLint("NonConstantResourceId")
    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item)
    {
        if (selectedItem != null)
        {
            final CfgRadioStations.Station s = selectedItem;
            selectedItem = null;
            switch (item.getItemId())
            {
            case R.id.radio_menu_edit:
                showEditDialog(s);
                return true;
            case R.id.radio_menu_delete:
                activity.getConfiguration().radioStations.delete(s);
                updateList();
                return true;
            }
        }
        return super.onContextItemSelected(item);
    }

    private static class StationAdapter extends ArrayAdapter<CfgRadioStations.Station>
    {
        StationAdapter(@NonNull Context context)
        {
            super(context, android.R.layout.simple_list_item_2, android.R.id.text1);
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent)
        {
            final View v = super.getView(position, convertView, parent);
            final CfgRadioStations.Station s = getItem(position);
            if (s != null)
            {
                ((TextView) v.findViewById(android.R.id.text1)).setText(s.name);
                ((TextView) v.findViewById(android.R.id.text2)).setText(s.url);
            }
            return v;
        }
    }
}
