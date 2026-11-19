package dev.ytmlyrics.source;

import dev.ytmlyrics.core.Candidate;
import dev.ytmlyrics.core.LyricsSource;
import dev.ytmlyrics.core.Song;
import dev.ytmlyrics.core.TimedLyrics;
import dev.ytmlyrics.core.TranslationSupplement;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class PersistenceTest {
    @Test public void defaultOrderStartsWithNeteaseAndQq() {
        var registry = new SourceRegistry(new MemoryPreferences());
        assertEquals(List.of("netease", "qqmusic", "lrclib"), registry.enabled().stream().map(LyricsSource::id).toList());
    }
    @Test public void savedOrderDisabledSourceAndBindingSurviveDefaultChange() {
        var preferences = new MemoryPreferences();
        preferences.edit().putString("source-order", "lrclib,qqmusic").putBoolean("enabled:lrclib", false).apply();
        var song = new Song("video", "Song", "Artist", "", 180000);
        var lyric = new Candidate("lrclib", "1", "Song", "Artist", "", 180000, "自写测试", null, false);
        new BindingStore(preferences).put(song, lyric);
        var registry = new SourceRegistry(preferences);
        assertEquals(List.of("lrclib", "qqmusic", "netease"), registry.ordered().stream().map(LyricsSource::id).toList());
        assertEquals(List.of("qqmusic", "netease"), registry.enabled().stream().map(LyricsSource::id).toList());
        assertEquals("QQ 音乐", registry.nameOf("qqmusic"));
        assertEquals(lyric, new BindingStore(preferences).get(song));
        registry.moveUp("qqmusic"); registry.setEnabled("qqmusic", false);
        var restored = new SourceRegistry(preferences);
        assertEquals("qqmusic", restored.ordered().get(0).id()); assertEquals(List.of("netease"),restored.enabled().stream().map(LyricsSource::id).toList());
    }
    private static LyricsSource source(String id) {
        return new LyricsSource() {
            public String id() { return id; }
            public String name() { return id; }
            public List<Candidate> search(Song song, String query) { return List.of(); }
        };
    }
    @Test public void orderAndDisabledStateSurviveNewRegistry() {
        var preferences = new MemoryPreferences();
        var providers = List.of(source("a"), source("b"), source("c"));
        var registry = new SourceRegistry(preferences, providers);
        registry.setEnabled("b", false); registry.moveUp("c");
        var restored = new SourceRegistry(preferences, providers);
        assertEquals(List.of("a", "c", "b"), restored.ordered().stream().map(LyricsSource::id).toList());
        assertEquals(List.of("a", "c"), restored.enabled().stream().map(LyricsSource::id).toList());
    }
    @Test public void removedProviderIsIgnoredAndNewProviderAppended() {
        var preferences = new MemoryPreferences();
        preferences.edit().putString("source-order", "b,removed,a").apply();
        var registry = new SourceRegistry(preferences, List.of(source("a"), source("b"), source("new")));
        assertEquals(List.of("b", "a", "new"), registry.ordered().stream().map(LyricsSource::id).toList());
    }
    @Test public void bindingIsPerPlaybackItemAndCanBeReplacedOrCleared() {
        var preferences = new MemoryPreferences();
        var store = new BindingStore(preferences);
        var song = new Song("one", "同名歌", "歌手", "", 180000);
        var other = new Song("two", "同名歌", "歌手", "", 180000);
        var lyric = new Candidate("a", "7", "同名歌", "歌手", "", 180000, "自写测试", "[00:01]自写测试", false);
        store.put(song, lyric);
        assertEquals(lyric, new BindingStore(preferences).get(song));
        assertNull(store.get(other));
        var replacement = new Candidate("b", "8", "同名歌", "歌手", "", 180000, "另一份测试", null, false);
        store.put(song, replacement); assertEquals(replacement, store.get(song));
        store.remove(song); assertNull(store.get(song));
    }
    @Test public void brokenBindingIsRemovedWithoutTouchingOtherPreferences() {
        var preferences = new MemoryPreferences();
        var song = new Song("one", "Song", "Artist", "", 1000);
        preferences.edit().putString("binding:one", "broken json").putBoolean("enabled:a", false).apply();
        assertNull(new BindingStore(preferences).get(song));
        assertFalse(preferences.contains("binding:one"));
        assertFalse(preferences.getBoolean("enabled:a", true));
    }
    @Test public void manualMixRestoresBothChoicesAndRemovingItKeepsTheOriginalBinding() {
        var prefs=new MemoryPreferences();
        var song=new Song("mix","Song","Artist","Album",10000);
        var other=new Song("other","Song","Artist","Album",10000);
        var original=new TimedLyrics.Line(1000,1500,"原文","旧译",
                List.of(new TimedLyrics.Word(1000,1400,"原文")));
        var translation=new TimedLyrics.Line(1100,1600,"原文","新译",List.of());
        var primary=new Candidate("qqmusic","7","Song","Artist","Album",10000,null,null,false,List.of(original),"");
        var donor=new Candidate("netease","8","Song","Artist","Album",10000,null,null,false,List.of(translation),"");
        new BindingStore(prefs).putMix(song,primary,donor,TranslationSupplement.manual(primary,donor));
        var reopened=new BindingStore(prefs);
        var saved=reopened.getMix(song,reopened.get(song));
        assertEquals("7",saved.primary().id());
        assertEquals("8",saved.donor().id());
        assertEquals("netease",saved.selection().translationSourceId());
        assertEquals("新译",saved.selection().timeline().get(0).translation());
        assertEquals(original.words(),saved.selection().timeline().get(0).words());
        assertFalse(reopened.hasMix(other));
        reopened.removeMix(song);
        assertFalse(reopened.hasMix(song));
        assertEquals("旧译",reopened.get(song).timeline().get(0).translation());
        reopened.putMix(song,primary,donor,TranslationSupplement.manual(primary,donor));
        reopened.put(song,primary);
        assertFalse(reopened.hasMix(song));
        reopened.putMix(song,primary,donor,TranslationSupplement.manual(primary,donor));
        reopened.remove(song);
        assertFalse(reopened.has(song));
        assertFalse(reopened.hasMix(song));
    }
}
