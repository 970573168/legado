package study;

import java.util.*;
import java.util.regex.*;

/** Speech text plus exact UTF-16 offsets into the displayed string. */
public final class ReadingText {
    public final String speech;
    private final int[] original;
    private final List<English.Span> words;
    private static final Pattern NOISE=Pattern.compile("[*_#~`|>\\p{So}\\uFE0F\\u200D\\s]+");

    public ReadingText(String raw,int offset){
        if(offset<0 || offset>raw.length()) throw new IllegalArgumentException("朗读位置无效");
        words=English.words(raw);
        int[] map=new int[raw.length()-offset];
        StringBuilder b=new StringBuilder();
        Matcher m=NOISE.matcher(raw).region(offset,raw.length());
        int pos=offset;
        while(m.find()){
            for(;pos<m.start();pos++){map[b.length()]=pos;b.append(raw.charAt(pos));}
            pos=m.end();
            if(b.length()>0 && pos<raw.length() && ".,!?".indexOf(raw.charAt(pos))<0){
                map[b.length()]=m.start();b.append(' ');
            }
        }
        for(;pos<raw.length();pos++){map[b.length()]=pos;b.append(raw.charAt(pos));}
        speech=b.toString();
        original=Arrays.copyOf(map,b.length());
    }
    /** The engine can report part of a contraction, one word, or a group of words. */
    public English.Span highlight(int start,int end){
        if(start<0 || start>=end || end>original.length)return null;
        int a=original[start], b=original[end-1]+1;
        English.Span first=null,last=null;
        for(English.Span w:words){
            if(w.start>=b)break;
            if(w.end<=a)continue;
            if(first==null)first=w;
            last=w;
        }
        return first==null?new English.Span(a,b):new English.Span(first.start,last.end);
    }
    public static English.Span hit(List<English.Span> words,int at){
        for(English.Span w:words)if(w.contains(at) || w.end==at)return w;
        return null;
    }
    /** Snap a drag in either direction to whole words, including wrapped lines. */
    public static English.Span selection(List<English.Span> words,int anchor,int to){
        English.Span from=hit(words,anchor);
        if(from==null)return null;
        int a=from.start,b=from.end;
        for(English.Span w:words){
            if(w.start<=to && w.end>b)b=w.end;
            if(w.end>to && w.start<a)a=w.start;
        }
        return new English.Span(a,b);
    }
}
