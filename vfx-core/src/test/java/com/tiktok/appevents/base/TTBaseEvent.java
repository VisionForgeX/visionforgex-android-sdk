package com.tiktok.appevents.base;

import org.json.JSONObject;

/** A stand-in for TikTok's event builder. */
public class TTBaseEvent {
    public final String name; public final JSONObject props;
    TTBaseEvent(String name, JSONObject props) { this.name = name; this.props = props; }
    public static Builder newBuilder(String name) { return new Builder(name); }
    public static class Builder {
        private final String name; private final JSONObject props = new JSONObject();
        Builder(String name) { this.name = name; }
        public Builder addProperty(String k, Object v) { try { props.put(k, v); } catch (Exception e) { } return this; }
        public TTBaseEvent build() { return new TTBaseEvent(name, props); }
    }
}
