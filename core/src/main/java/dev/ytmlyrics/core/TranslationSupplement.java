package dev.ytmlyrics.core;

import java.util.ArrayList;
import java.util.List;

/** Supplements the winning word timeline without changing its original source or ranking. */
public final class TranslationSupplement {
    private record Aligned(List<TimedLyrics.Line> lines, int added) {}
    public record Manual(Candidate candidate, int translatedLines) {}

    private TranslationSupplement() {}

    static Candidate apply(Song song, Candidate primary, List<Candidate> candidates) {
        if (primary == null || !primary.hasWords()) return primary;
        var timeline = primary.timeline();
        if (timeline.stream().noneMatch(line -> !line.text().isBlank() && line.translation().isBlank())) return primary;
        String album = Matching.albumKey(primary.album());
        Aligned best = null;
        String donorId = "";
        for (Candidate donor : candidates) {
            if (primary.sourceId().equals(donor.sourceId()) || !donor.hasTranslation()
                    || !Matching.sameTitle(primary.title(), donor.title())
                    || !Matching.sameArtists(primary.artist(), donor.artist())
                    || (song.durationMs() > 0 && !Matching.near(song.durationMs(), donor.durationMs(), 2000))
                    || !Matching.near(primary.durationMs(), donor.durationMs(), 2000)) continue;
            String otherAlbum = Matching.albumKey(donor.album());
            if (!album.isEmpty() && !otherAlbum.isEmpty() && !album.equals(otherAlbum)) continue;
            Aligned aligned = align(timeline, donor.timeline(), false, false);
            if (aligned.added() > (best == null ? 0 : best.added())) {
                best = aligned;
                donorId = donor.sourceId();
            }
        }
        if (best == null) return primary;
        return withTranslations(primary, best.lines(), donorId);
    }

    /** Manual selection may ignore catalog labels, but never bypasses timing and original-text agreement. */
    public static Manual manual(Candidate primary, Candidate donor) {
        if (!primary.hasWords() || !donor.hasTranslation()
                || (primary.sourceId().equals(donor.sourceId()) && primary.id().equals(donor.id()))
                || (primary.durationMs() > 0 && donor.durationMs() > 0
                    && !Matching.near(primary.durationMs(), donor.durationMs(), 2000))) return null;
        boolean sameLabels = Matching.sameTitle(primary.title(), donor.title())
                && Matching.sameArtists(primary.artist(), donor.artist());
        Aligned aligned = align(primary.timeline(), donor.timeline(), true, !sameLabels);
        return aligned.added() == 0 ? null
                : new Manual(withTranslations(primary, aligned.lines(), donor.sourceId()), aligned.added());
    }

    public static Candidate withTranslations(Candidate primary, List<TimedLyrics.Line> lines, String sourceId) {
        return new Candidate(primary.sourceId(), primary.id(), primary.title(), primary.artist(), primary.album(),
                primary.durationMs(), primary.plain(), primary.synced(), primary.instrumental(), lines,
                primary.enhancementError(), sourceId);
    }

    private static Aligned align(List<TimedLyrics.Line> primary, List<TimedLyrics.Line> donor,
                                 boolean replaceExisting, boolean requireDistinct) {
        var agreement = LyricAlignment.compare(primary, donor);
        if (requireDistinct && !agreement.corroboratesRecording()) return new Aligned(primary, 0);
        List<TimedLyrics.Line> combined = new ArrayList<>(primary);
        int added = 0;
        for (var pair : agreement.pairs()) {
            int index = pair.first();
            var line = primary.get(index);
            String text = donor.get(pair.second()).translation();
            if ((replaceExisting || line.translation().isBlank()) && !text.isBlank()) {
                combined.set(index, new TimedLyrics.Line(line.startMs(), line.endMs(), line.text(), text, line.words()));
                added++;
            }
        }
        return new Aligned(combined, added);
    }
}
