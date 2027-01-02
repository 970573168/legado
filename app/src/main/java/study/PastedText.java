package study;

import java.util.regex.*;

/** Plain reading material. The unmodified source stays in the book, including Markdown.
 * Construct the model directly, so pasted tags, pipes and arrows cannot create choices. */
public final class PastedText {
    public static final String KEY_PREFIX="paste-";
    public static final int PAGE_SIZE=32;
    private static final int CHUNK=1500;
    private static final Pattern LATIN=Pattern.compile("[A-Za-z]");
    private static final Pattern CJK=Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");
    private static final Pattern NUMBER=Pattern.compile("^(?:[（(]?[0-9]{1,5}[.．、)）:：])\\s*(?=[A-Za-z])");
    private static final Pattern PREFIX=Pattern.compile("^(?:#{1,6}|[-+*>•])\\s+");
    private static final Pattern DIVIDER=Pattern.compile("^(?:[-=_*]{3,}|```[a-zA-Z0-9_-]*)$");
    private static final Pattern EN_LABEL=Pattern.compile("^(?:英文|例句|例子)\\s*[：:]\\s*(?=[A-Za-z“\"'])");

    private final Script book=new Script();
    private final Script.Scene scene=new Script.Scene("text",1);
    public boolean hasEnglish,hasChinese;
    private String en="",role="";
    private final StringBuilder zh=new StringBuilder();

    private PastedText(){
        book.paste=this;
        book.scenes.put(scene.id,scene);
        scene.end=true;
    }
    static Script parse(String source){
        if(source.length()>500000)throw new IllegalArgumentException("请将超过 50 万字符的文本分成几篇。");
        PastedText p=new PastedText();
        for(String raw:source.split("\\r\\n|[\\n\\r\\u2028\\u2029]"))p.line(raw);
        p.flush();
        if(p.scene.lines.isEmpty())throw new IllegalArgumentException("请粘贴或输入正文。");
        Script.Line first=p.scene.lines.get(0);
        String title=first.en.isEmpty()?first.zh.split("\\n",2)[0]:first.en.substring(speechStart(first));
        p.book.title=title.codePointCount(0,title.length())<=36?title:title.substring(0,title.offsetByCodePoints(0,36))+"…";
        return p.book;
    }
    public static int speechStart(Script.Line line){
        Matcher n=NUMBER.matcher(line.en);
        return n.find()?n.end():0;
    }
    private void line(String raw){
        String s=raw.replace('\u00a0',' ').replace('　',' ').replace("\uFEFF","").trim();
        if(s.isEmpty() || DIVIDER.matcher(s).matches())return;
        boolean heading=s.startsWith("#") || s.startsWith("**") && s.endsWith("**");
        s=PREFIX.matcher(s).replaceFirst("").trim();
        s=s.replace("**","").replace("__","").replace("`","").trim();
        if(s.length()>2 && s.startsWith("*") && s.endsWith("*"))s=s.substring(1,s.length()-1).trim();
        if(s.isEmpty())return;
        // Keep Chinese explanations intact even if they quote an English term.
        if(EN_LABEL.matcher(s).find())s=EN_LABEL.matcher(s).replaceFirst("");
        Matcher cjk=CJK.matcher(s);
        int split=cjk.find()?cjk.start():s.length();
        if(split==0 || !LATIN.matcher(s.substring(0,split)).find()){
            note(s);
            return;
        }
        String english=s.substring(0,split);
        if(split<s.length()){
            int end=split;
            while(end>0 && (Character.isWhitespace(s.charAt(end-1)) || "|｜:：—–-".indexOf(s.charAt(end-1))>=0))end--;
            english=s.substring(0,end);
        }
        flush();
        role=heading || NUMBER.matcher(english).find()?"heading":"";
        int start=0;
        while(english.length()-start>CHUNK){
            int end=cut(english,start);
            en=english.substring(start,end).trim();
            flush();
            start=end;
        }
        en=english.substring(start).trim();
        if(split<s.length())note(s.substring(split));
    }
    // Split oversized paragraphs below Android's utterance limit without splitting a surrogate pair.
    private static int cut(String s,int start){
        int end=start+CHUNK;
        for(int i=end-1;i>=start+CHUNK/2;i--){
            char c=s.charAt(i);
            if(Character.isWhitespace(c) || "。！？.!?".indexOf(c)>=0)return i+1;
        }
        return Character.isLowSurrogate(s.charAt(end))?end-1:end;
    }
    private void note(String s){
        if(zh.length()+1+s.length()>CHUNK && zh.length()>0)flush();
        if(zh.length()>0)zh.append('\n');
        int start=0;
        while(s.length()-start>CHUNK){
            int end=cut(s,start);
            zh.append(s,start,end);
            flush();
            start=end;
        }
        zh.append(s,start,s.length());
    }
    private void flush(){
        if(en.isEmpty() && zh.length()==0)return;
        int n=scene.lines.size()+1;
        if(n>20000)throw new IllegalArgumentException("段落超过 2 万，请分成几篇。");
        scene.lines.add(new Script.Line("p"+n,role,en,zh.toString(),null,n));
        hasEnglish|=!en.isEmpty();
        hasChinese|=zh.length()>0;
        en="";role="";zh.setLength(0);
    }
}
