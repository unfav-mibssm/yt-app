package com.example.ytlite;

public final class VideoItem {
    public final String id;
    public final String title;
    public final String channel;
    public final String thumb;
    public final int durationSec;

    public VideoItem(String id, String title, String channel, String thumb, int durationSec) {
        this.id = id;
        this.title = title;
        this.channel = channel;
        this.thumb = thumb;
        this.durationSec = durationSec;
    }
}
