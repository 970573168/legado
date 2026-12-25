package study;

import java.util.*;
import java.util.regex.*;

/** Ranges in the original string; never use a substring search to recover repeated words. */
public final class WordTrack {
    private static final Pattern TOKEN=Pattern.compile("[\\p{L}\\p{N}]+(?:['’‐‑-][\\p{L}\\p{N}]+|(?<=\\d)[.,](?=\\d)\\d+)*");
    private final List<English.Span> ranges=new ArrayList<>();
    private final String text;
    public WordTrack(String source,int offset){
        text=source;
        Matcher m=TOKEN.matcher(source).region(offset,source.length());
        while(m.find())ranges.add(new English.Span(m.start(),m.end()));
    }
    public int size(){return ranges.size();}
    public English.Span at(int i){return ranges.get(i);}
    public String word(int i){return at(i).text(text);}
    public static String term(String raw){return raw.trim().replaceAll("[\\s\\u00a0]+"," ");}
}
