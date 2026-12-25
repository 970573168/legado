package study;

import java.util.*;
import java.util.regex.*;

/** Work on a complete logical paragraph, before pagination. All offsets are UTF-16, end exclusive. */
public final class English {
    private English(){}
    public static final class Span {
        public final int start,end;
        Span(int start,int end){this.start=start;this.end=end;}
        public String text(String source){return source.substring(start,end);}
        public boolean contains(int offset){return start<=offset && offset<end;}
    }
    private static final Pattern WORD=Pattern.compile("[A-Za-z]+(?:['’‐‑-][A-Za-z]+)*");
    private static final Pattern ABBR=Pattern.compile("(?i)(?:^|[^a-z])(?:mr|mrs|ms|dr|prof|sr|jr|vs|e\\.g|i\\.e|(?:[a-z]\\.)+[a-z])\\.$");
    private static final Pattern BLOCK=Pattern.compile("[\\p{IsHan}。！？；，：、【】]|(?:\\r?\\n)[ \\t]*(?:\\r?\\n)");
    public static List<Span> words(String text){
        List<Span> spans=new ArrayList<>();
        Matcher m=WORD.matcher(text);
        while(m.find())spans.add(new Span(m.start(),m.end()));
        return spans;
    }
    private static boolean terminal(String s,int i,int start,int end){
        char c=s.charAt(i);
        if(c=='!' || c=='?')return true;
        if(c!='.')return false;
        if(i+1<end && !Character.isWhitespace(s.charAt(i+1)) && "\"”’')".indexOf(s.charAt(i+1))<0)return false;
        return !ABBR.matcher(s.substring(Math.max(start,i-32),i+1)).find();
    }
    private static void add(String s,int a,int b,List<Span> out){
        while(a<b && Character.isWhitespace(s.charAt(a)))a++;
        while(b>a && Character.isWhitespace(s.charAt(b-1)))b--;
        if(a<b && WORD.matcher(s).region(a,b).find())out.add(new Span(a,b));
    }
    private static void segment(String s,int a,int b,List<Span> out){
        for(int i=a;i<b;i++){
            if(!terminal(s,i,a,b))continue;
            int j=i+1;
            while(j<b && "?!.\"”’')".indexOf(s.charAt(j))>=0)j++;
            add(s,a,j,out);
            a=j;i=j-1;
        }
        add(s,a,b,out);
    }
    public static List<Span> sentences(String text){
        List<Span> out=new ArrayList<>();
        Matcher m=BLOCK.matcher(text);int a=0;
        while(m.find()){segment(text,a,m.start(),out);a=m.end();}
        segment(text,a,text.length(),out);
        return out;
    }
    /** Only for output. Do not use the cleaned text to locate the original on screen. */
    public static String forSpeech(String sentence){
        return sentence.replaceAll("[*_#~`|>]+"," ").replaceAll("[\\p{So}\\uFE0F\\u200D]+"," ")
                .replaceAll("\\s+"," ").replaceAll(" +([.,!?])","$1").trim();
    }
}
