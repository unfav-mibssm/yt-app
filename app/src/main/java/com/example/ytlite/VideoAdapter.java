package com.example.ytlite;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class VideoAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<VideoItem> items = new ArrayList<VideoItem>();
    private boolean shorts;

    public VideoAdapter(Context c) {
        inflater = LayoutInflater.from(c);
    }

    public void setShorts(boolean s) {
        shorts = s;
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    public void addAll(List<VideoItem> more) {
        items.addAll(more);
        notifyDataSetChanged();
    }

    public String[] ids() {
        String[] a = new String[items.size()];
        for (int i = 0; i < a.length; i++) a[i] = items.get(i).id;
        return a;
    }

    public String[] channels() {
        String[] a = new String[items.size()];
        for (int i = 0; i < a.length; i++) a[i] = items.get(i).channel == null ? "" : items.get(i).channel;
        return a;
    }

    public String[] titles() {
        String[] a = new String[items.size()];
        for (int i = 0; i < a.length; i++) a[i] = items.get(i).title;
        return a;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public VideoItem getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    private static final class Holder {
        RatioImageView thumb;
        TextView title;
        TextView channel;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        Holder h;
        if (v == null) {
            v = inflater.inflate(R.layout.item_video, parent, false);
            h = new Holder();
            h.thumb = (RatioImageView) v.findViewById(R.id.thumb);
            h.title = (TextView) v.findViewById(R.id.title);
            h.channel = (TextView) v.findViewById(R.id.channel);
            v.setTag(h);
        } else {
            h = (Holder) v.getTag();
        }
        VideoItem it = items.get(position);
        h.thumb.setRatio(shorts ? 9f / 14f : 16f / 9f);
        h.title.setText(it.title);
        h.channel.setText(it.channel);
        ImageLoader.load(it.thumb, h.thumb);
        return v;
    }
}
