package com.eddyizm.tempus.util;

import com.eddyizm.tempus.subsonic.models.*;
import java.util.*;

/** LRC/OpenSubsonic times are milliseconds. Positive offset displays a line sooner. */
public final class LyricsTiming {
    public static LyricsList parse(String lrc) {
        // Piterfy: parser w PiterfyLyricsSync (znaczniki <mm:ss.xx> z LRC "enhanced" są usuwane, [offset:] czytany z dowolnej linii)
        PiterfyLyricsSync.Parsed parsed = PiterfyLyricsSync.parseLrc(lrc);
        StructuredLyrics lyrics = new StructuredLyrics();
        ArrayList<Line> lines = new ArrayList<>();
        for (PiterfyLyricsSync.Entry entry : parsed.getLines()) {
            Line line = new Line(); line.setStart(entry.getStart()); line.setValue(entry.getText()); lines.add(line);
        }
        lyrics.setOffset(parsed.getOffset());
        lyrics.setSynced(!lines.isEmpty()); lyrics.setLine(lines); lyrics.setLang("und");
        LyricsList result = new LyricsList(); result.setStructuredLyrics(Collections.singletonList(lyrics)); return result;
    }
    public static int active(List<Line> lines, long position, int offset) {
        int active = -1;
        for (int i = 0; i < lines.size(); i++) {
            Integer start = lines.get(i).getStart();
            if (start != null && start <= position + offset) active = i;
        }
        return active;
    }
    public static boolean hasLines(LyricsList list) {
        return list != null && list.getStructuredLyrics() != null && list.getStructuredLyrics().stream()
            .anyMatch(LyricsTiming::usable);
    }
    private static boolean usable(StructuredLyrics lyrics) {
        return lyrics != null && lyrics.getLine() != null && lyrics.getLine().stream()
            .anyMatch(line -> line != null && line.getValue() != null && (!lyrics.getSynced() || line.getStart() != null));
    }
    public static StructuredLyrics preferred(LyricsList list) {
        if (!hasLines(list)) return null;
        return list.getStructuredLyrics().stream().filter(LyricsTiming::usable)
            .sorted(Comparator.comparing(x -> !x.getSynced())).findFirst().orElse(null);
    }
}
