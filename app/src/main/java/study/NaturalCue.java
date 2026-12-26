package study;

import java.util.*;

/** Keep sentence audio intact. Advance the visual cursor only when the engine lacks word cues. */
public final class NaturalCue {
    private final WordTrack words;
    private final int[] starts;
    public final int duration;
    private int current=-1;
    private boolean timed;
    public NaturalCue(String source,int offset){
        words=new WordTrack(source,offset);
        starts=new int[words.size()];
        int total=0;
        for(int i=0;i<starts.length;i++){
            starts[i]=total;
            English.Span w=words.at(i);
            total+=125+Math.min(10,w.end-w.start)*47;
            if(w.end<source.length() && ",;:—".indexOf(source.charAt(w.end))>=0)total+=160;
        }
        duration=Math.max(total,1);
    }
    public English.Span estimate(long elapsed){
        if(timed || starts.length==0)return null;
        int i=Math.max(0,current);
        while(i+1<starts.length && starts[i+1]<=elapsed)i++;
        if(i==current)return null;
        current=i;
        return words.at(i);
    }
    public English.Span exact(English.Span range){
        if(range==null)return null;
        for(int i=0;i<starts.length;i++){
            English.Span w=words.at(i);
            if(w.start>=range.end)break;
            if(w.end<=range.start)continue;
            if(i+1<starts.length && words.at(i+1).start<range.end)return null;
            if(timed && i<=current)return null;
            timed=true;
            current=i;
            return w;
        }
        return null;
    }
    public boolean hasTiming(){return timed;}
    public static List<Integer> ends(String source,int offset){
        List<Integer> ends=new ArrayList<>();
        for(English.Span s:English.sentences(source))
            if(s.end>offset && s.end<source.length())ends.add(s.end);
        ends.add(source.length());
        return ends;
    }
}
