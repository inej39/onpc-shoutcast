/*
 * Enhanced Music Controller
 * Radio stations extension: list of internet radio URLs inside the "Channels" tab.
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

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.InputType;
import android.view.ContextMenu;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.mkulesh.onpc.MainActivity;
import com.mkulesh.onpc.R;
import com.mkulesh.onpc.config.CfgFavoriteShortcuts;
import com.mkulesh.onpc.config.CfgRadioStations;
import com.mkulesh.onpc.iscp.ConnectionIf;
import com.mkulesh.onpc.iscp.messages.InputSelectorMsg;
import com.mkulesh.onpc.iscp.messages.ServiceType;
import com.mkulesh.onpc.utils.Logging;
import com.mkulesh.onpc.widgets.DraggableItemView;
import com.mobeta.android.dslv.DragSortListView;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

/**
 * Station list shown in the "Channels" tab when the "Shoutcast Radio" channel is selected.
 */
final class RadioPanel
{
    private final MainActivity activity;
    private final Fragment owner;
    private final View panel;
    private final DragSortListView listView;
    private final StationAdapter adapter;
    private CfgRadioStations.Station selectedItem = null;

    RadioPanel(@NonNull final MainActivity activity, @NonNull final Fragment owner, @NonNull final View panel)
    {
        this.activity = activity;
        this.owner = owner;
        this.panel = panel;
        listView = panel.findViewById(R.id.radio_list);
        adapter = new StationAdapter(activity);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, pos, id) ->
        {
            final CfgRadioStations.Station s = adapter.getItem(pos);
            if (s != null)
            {
                RadioPlayer.play(activity, s.name, s.url);
            }
        });
        listView.setDropListener((int from, int to) ->
        {
            activity.getConfiguration().radioStations.move(from, to);
            refresh();
        });
        owner.registerForContextMenu(listView);

        panel.findViewById(R.id.radio_add).setOnClickListener(v -> showEditDialog(null));
        panel.findViewById(R.id.radio_import).setOnClickListener(v -> importFromClipboard());
        panel.findViewById(R.id.radio_export).setOnClickListener(v -> exportToClipboard());
        refresh();
    }

    void refresh()
    {
        final List<CfgRadioStations.Station> stations = activity.getConfiguration().radioStations.getStations();
        adapter.setItems(stations);
        panel.findViewById(R.id.radio_howto).setVisibility(stations.isEmpty() ? View.VISIBLE : View.GONE);
        listView.setVisibility(stations.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void addToShortcuts(final CfgRadioStations.Station station)
    {
        final CfgFavoriteShortcuts cfg = activity.getConfiguration().favoriteShortcuts;
        for (CfgFavoriteShortcuts.Shortcut sc : cfg.getShortcuts())
        {
            if (sc.isRadio() && station.url.equals(sc.getUrl()))
            {
                Toast.makeText(activity, R.string.radio_shortcut_exists, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        final ConnectionIf.ProtoType proto = activity.isConnected() ?
                activity.getStateManager().getState().protoType : ConnectionIf.ProtoType.ISCP;
        cfg.updateShortcut(new CfgFavoriteShortcuts.Shortcut(cfg.getNextId(), proto,
                InputSelectorMsg.InputType.NONE, ServiceType.UNKNOWN, station.url, station.name,
                CfgFavoriteShortcuts.Shortcut.RADIO_FLAG), station.name);
        Toast.makeText(activity, R.string.radio_shortcut_added, Toast.LENGTH_SHORT).show();
        for (Fragment f : owner.getParentFragmentManager().getFragments())
        {
            if (f instanceof ShortcutsFragment)
            {
                ((ShortcutsFragment) f).refresh();
            }
        }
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
        final EditText logo = new EditText(activity);
        logo.setHint(R.string.radio_logo_hint);
        logo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (station != null)
        {
            name.setText(station.name);
            url.setText(station.url);
            logo.setText(station.logo);
        }
        box.addView(name);
        box.addView(url);
        box.addView(logo);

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
            final String l = logo.getText().toString().trim();
            if (!l.isEmpty() && !l.toLowerCase().startsWith("http://") && !l.toLowerCase().startsWith("https://"))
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
                cfg.add(n, u, l);
            }
            else
            {
                cfg.update(station, n, u, l);
                RadioLogos.invalidate(station);
            }
            dialog.dismiss();
            refresh();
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
                Toast.makeText(activity, activity.getString(R.string.radio_imported, n), Toast.LENGTH_SHORT).show();
                refresh();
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

    void onCreateContextMenu(@NonNull ContextMenu menu, ContextMenu.ContextMenuInfo menuInfo)
    {
        final AdapterView.AdapterContextMenuInfo acmi = (AdapterView.AdapterContextMenuInfo) menuInfo;
        selectedItem = adapter.getItem(acmi.position);
        if (selectedItem != null)
        {
            activity.getMenuInflater().inflate(R.menu.radio_context_menu, menu);
        }
    }

    boolean onContextItemSelected(@NonNull MenuItem item)
    {
        final int id = item.getItemId();
        if (selectedItem == null ||
                (id != R.id.radio_menu_edit && id != R.id.radio_menu_shortcut && id != R.id.radio_menu_delete))
        {
            return false;
        }
        final CfgRadioStations.Station s = selectedItem;
        selectedItem = null;
        if (id == R.id.radio_menu_edit)
        {
            showEditDialog(s);
        }
        else if (id == R.id.radio_menu_shortcut)
        {
            addToShortcuts(s);
        }
        else
        {
            activity.getConfiguration().radioStations.delete(s);
            refresh();
        }
        return true;
    }

    private static class StationAdapter extends BaseAdapter
    {
        private final LayoutInflater inflater;
        private final List<CfgRadioStations.Station> items = new ArrayList<>();

        StationAdapter(@NonNull Context context)
        {
            inflater = (LayoutInflater) context.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        }

        void setItems(final List<CfgRadioStations.Station> newItems)
        {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @Override
        public int getCount()
        {
            return items.size();
        }

        @Override
        public CfgRadioStations.Station getItem(int position)
        {
            return position < items.size() ? items.get(position) : null;
        }

        @Override
        public long getItemId(int position)
        {
            return position < items.size() ? items.get(position).id : 0;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent)
        {
            final DraggableItemView view = convert == null ?
                    (DraggableItemView) inflater.inflate(R.layout.draggable_item_view, parent, false) :
                    (DraggableItemView) convert;
            final CfgRadioStations.Station s = items.get(position);
            view.setTag(s.id);
            view.setText(s.name);
            view.setCheckBoxVisibility(View.GONE);
            return view;
        }
    }
}
