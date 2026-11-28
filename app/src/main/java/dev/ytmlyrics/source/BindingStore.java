package dev.ytmlyrics.source;

import android.content.SharedPreferences;
import dev.ytmlyrics.core.Candidate;
import dev.ytmlyrics.core.Song;
import dev.ytmlyrics.core.TimedLyrics;
import dev.ytmlyrics.core.TranslationSupplement;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit user selections survive restarts in YTM's private app storage. */
public final class BindingStore {
    public record Mix(Candidate primary, Candidate donor, Candidate selection) {}
    private final SharedPreferences preferences;
    public BindingStore(SharedPreferences preferences) { this.preferences = preferences; }
    public boolean has(Song song) { return preferences.contains(key(song)); }
    public boolean hasMix(Song song) { return preferences.contains(mixKey(song)); }
    private static String key(Song song) { return "binding:" + song.key(); }
    private static String mixKey(Song song) { return "binding-mix:" + song.key(); }
    public Candidate get(Song song) {
        String json = preferences.getString(key(song), null);
        if (json == null) return null;
        try {
            return decode(new JSONObject(json));
        } catch (JSONException error) {
            remove(song);
            return null;
        }
    }
    static Candidate decode(JSONObject value) throws JSONException {
            List<TimedLyrics.Line> enhanced;
            String warning = "";
            try { enhanced = LyricsJson.lines(value.optJSONArray("enhanced")); }
            catch (JSONException | IllegalArgumentException error) { enhanced = List.of(); warning = "增强缓存损坏，等待重新取词"; }
            return new Candidate(value.getString("source"), value.getString("id"), value.getString("title"),
                    value.getString("artist"), value.optString("album"), value.getLong("duration"),
                    value.isNull("plain") ? null : value.optString("plain"),
                    value.isNull("synced") ? null : value.optString("synced"), value.optBoolean("instrumental"), enhanced, warning);
    }
    public void put(Song song, Candidate candidate) {
        try {
            preferences.edit().putString(key(song),encode(candidate).toString()).remove(mixKey(song)).apply();
        } catch (JSONException error) { throw new IllegalArgumentException("歌词绑定无法保存", error); }
    }
    static JSONObject encode(Candidate candidate) throws JSONException {
            String legacySynced=candidate.synced();
            if((legacySynced==null || legacySynced.isBlank()) && candidate.hasSynced()) {
                StringBuilder lrc=new StringBuilder();
                for(var line:candidate.timeline()) {
                    long time=line.startMs();
                    lrc.append(String.format(java.util.Locale.ROOT,"[%02d:%02d.%03d]%s\n",time/60000,(time/1000)%60,time%1000,line.text()));
                }
                legacySynced=lrc.toString();
            }
            JSONObject value = new JSONObject().put("source", candidate.sourceId()).put("id", candidate.id())
                    .put("title", candidate.title()).put("artist", candidate.artist()).put("album", candidate.album())
                    .put("duration", candidate.durationMs()).put("plain", candidate.plain() == null ? JSONObject.NULL : candidate.plain())
                    .put("synced", legacySynced == null ? JSONObject.NULL : legacySynced)
                    .put("schema", 3).put("instrumental",candidate.instrumental()).put("enhanced",LyricsJson.lines(candidate.enhanced()));
            return value;
    }
    public void putMix(Song song, Candidate primary, Candidate donor, TranslationSupplement.Manual result) {
        try {
            var original = primary.timeline();
            var mixed = result.candidate().timeline();
            var changes = new JSONArray();
            for (int i=0; i<original.size(); i++) {
                String translation = mixed.get(i).translation();
                if (!original.get(i).translation().equals(translation))
                    changes.put(new JSONObject().put("line",i).put("translation",translation));
            }
            // Keep the unmodified primary in the existing key. No duplicated word timing in the mix.
            var mix = new JSONObject().put("donor",encode(donor)).put("changes",changes);
            preferences.edit().putString(key(song),encode(primary).toString())
                    .putString(mixKey(song),mix.toString()).apply();
        } catch (JSONException error) { throw new IllegalArgumentException("手动拼接无法保存", error); }
    }
    public Mix getMix(Song song, Candidate primary) {
        String json = preferences.getString(mixKey(song), null);
        if (json == null || primary == null) return null;
        try {
            var value = new JSONObject(json);
            var donor = decode(value.getJSONObject("donor"));
            var lines = new ArrayList<>(primary.timeline());
            var changes = value.getJSONArray("changes");
            int previous = -1;
            if (!primary.hasWords() || !donor.hasTranslation()) throw new JSONException("Missing mix source data");
            for (int i=0; i<changes.length(); i++) {
                var item = changes.getJSONObject(i);
                int index = item.getInt("line");
                String text = item.getString("translation");
                if (index <= previous || index >= lines.size() || text.isBlank()) throw new JSONException("Invalid mix line");
                var row = lines.get(index);
                lines.set(index, new TimedLyrics.Line(row.startMs(),row.endMs(),row.text(),text,row.words()));
                previous = index;
            }
            return new Mix(primary, donor, TranslationSupplement.withTranslations(primary,lines,donor.sourceId()));
        } catch (JSONException error) {
            removeMix(song);
            return null;
        }
    }
    public void removeMix(Song song) { preferences.edit().remove(mixKey(song)).apply(); }
    public void remove(Song song) { preferences.edit().remove(key(song)).remove(mixKey(song)).apply(); }
}
