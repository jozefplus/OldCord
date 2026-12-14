package com.s1cord;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class ItemAdapter extends BaseAdapter {
    private final LayoutInflater inf;
    public final List<Item> items = new ArrayList<Item>();

    public ItemAdapter(Context c) {
        inf = LayoutInflater.from(c);
    }

    public int getCount() {
        return items.size();
    }

    public Item getItem(int i) {
        return items.get(i);
    }

    public long getItemId(int i) {
        return i;
    }

    public int getViewTypeCount() {
        return 2;
    }

    public int getItemViewType(int i) {
        return items.get(i).header ? 1 : 0;
    }

    public boolean areAllItemsEnabled() {
        return false;
    }

    public boolean isEnabled(int i) {
        return !items.get(i).header;
    }

    public View getView(int pos, View v, ViewGroup parent) {
        Item it = items.get(pos);
        if (it.header) {
            if (v == null) v = inf.inflate(R.layout.row_header, parent, false);
            ((TextView) v.findViewById(R.id.title)).setText(it.title);
            return v;
        }
        if (v == null) v = inf.inflate(R.layout.row_item, parent, false);
        ((TextView) v.findViewById(R.id.title)).setText(it.title);
        ImageView ic = (ImageView) v.findViewById(R.id.icon);
        if (it.icon == null && it.id != null && it.id.equals("@me")) {
            ic.setTag(null);
            ic.setImageResource(android.R.drawable.ic_menu_myplaces);
        } else if (it.icon == null) {
            ic.setTag(null);
            ic.setImageDrawable(null);
        } else {
            Img.load(ic, it.icon, 64);
        }
        return v;
    }
}
