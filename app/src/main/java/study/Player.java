package study;

import java.util.*;
import static study.Script.*;

/**
 * Pure transition logic. Keep one instance per active book. Call on one serialized
 * dispatcher. Persist next.save() before exposing next or starting its audio.
 * Each asynchronous operation captures its Player instance as an identity token.
 */
public final class Player {
    public enum Mode { EN, ZH, EN_ZH, ZH_EN }
    public enum Phase { NARRATE, OPTION, WAIT, REPLY, REACTION, DELAY, END }
    public final Script book;
    public final Scene scene;
    public final Phase phase;
    public final Mode mode;
    public final String lineId;
    public final int part;
    public final int offset;
    private final String overrideLanguage;
    public final List<String> history;
    private Player(Script b,Scene s,Mode m,Phase p,String key,int part,List<String> history){
        this(b,s,m,p,key,part,history,0,"");
    }
    private Player(Script b,Scene s,Mode m,Phase p,String key,int part,List<String> history,int offset,String lang){
        this.offset=offset;
        this.overrideLanguage=lang;
        book=b;scene=s;mode=m;phase=p;lineId=key;this.part=part;
        this.history=Collections.unmodifiableList(new ArrayList<>(history));
        verify();
    }
    private static void require(boolean ok){
        if(!ok)throw new IllegalArgumentException("进度与剧本不匹配");
    }
    private void verify(){
        require(scene!=null && mode!=null);
        require(part==0 || (part==1 && bilingual() && speaking()));
        switch(phase){
            case NARRATE:require(scene.lines.contains(scene.find(lineId)));break;
            case REACTION:require(scene.owner(scene.find(lineId))!=null);break;
            case OPTION:case REPLY:case DELAY:require(scene.choices.contains(scene.find(lineId)));break;
            case WAIT:case END:require(lineId.isEmpty() && scene.end==(phase==Phase.END));break;
        }
        if(book.paste!=null && speaking())require(!text().isEmpty());
        require(overrideLanguage.isEmpty() || (speaking() && !bilingual() &&
            (overrideLanguage.equals("en-US") || overrideLanguage.equals("zh-CN"))));
        require(offset==0 || (speaking() && offset>0 && offset<text().length()
            && !Character.isLowSurrogate(text().charAt(offset))));
        for(String id:history)require(book.scenes.containsKey(id));
    }
    private boolean bilingual(){return mode==Mode.EN_ZH || mode==Mode.ZH_EN;}
    public boolean speaking(){return phase==Phase.NARRATE || phase==Phase.OPTION || phase==Phase.REPLY || phase==Phase.REACTION;}
    public Line selected(){
        if(phase==Phase.REACTION)return scene.owner(scene.find(lineId));
        if(phase==Phase.REPLY || phase==Phase.DELAY)return scene.find(lineId);
        return null;
    }
    public String language(){
        if(!speaking())return "";
        if(!overrideLanguage.isEmpty())return overrideLanguage;
        return ((mode==Mode.EN || mode==Mode.EN_ZH)==(part==0))?"en-US":"zh-CN";
    }
    public String text(){
        if(!speaking())return "";
        Line l=scene.find(lineId);
        return language().equals("en-US")?l.en:l.zh;
    }
    public static Player start(Script b,Mode m){return enter(b,b.first(),m,Collections.<String>emptyList());}
    private static Player enter(Script b,Scene s,Mode m,List<String> stack){
        if(b.paste!=null){
            if(!b.paste.hasEnglish)m=Mode.ZH;
            if(!b.paste.hasChinese)m=Mode.EN;
            return paragraphFrom(b,m,0);
        }
        return new Player(b,s,m,Phase.NARRATE,s.lines.get(0).id,0,stack);
    }
    // Pasted paragraphs may have just one language. Skip missing parts without
    // synthesizing placeholders or advancing the visible cursor through blank text.
    private static Player paragraphFrom(Script b,Mode m,int index){
        Scene s=b.first();
        boolean firstEnglish=m==Mode.EN || m==Mode.EN_ZH;
        boolean both=m==Mode.EN_ZH || m==Mode.ZH_EN;
        for(int i=index;i<s.lines.size();i++){
            Line line=s.lines.get(i);
            int part=(firstEnglish?line.en:line.zh).isEmpty()?1:0;
            if(part==0 || both)
                return new Player(b,s,m,Phase.NARRATE,line.id,part,Collections.<String>emptyList());
        }
        return new Player(b,s,m,Phase.END,"",0,Collections.<String>emptyList());
    }
    public int paragraphIndex(){
        require(book.paste!=null);
        return phase==Phase.END?scene.lines.size()-1:scene.find(lineId).number-1;
    }
    Player paragraph(int index){
        require(book.paste!=null && index>=0 && index<scene.lines.size());
        Line line=scene.lines.get(index);
        if(line.en.isEmpty())return seek(line.id,"zh-CN",0);
        if(line.zh.isEmpty())return seek(line.id,"en-US",0);
        return paragraphFrom(book,mode,index);
    }
    private Player at(Phase p,String key,int i){return new Player(book,scene,mode,p,key,i,history);}
    /** A seek may replay any narration, but cannot commit an unselected answer. */
    public Player seek(String id,String lang,int position){
        require("en-US".equals(lang) || "zh-CN".equals(lang));
        Line line=scene.find(id);
        require(line!=null);
        boolean reply=line.target!=null;
        Line owner=scene.owner(line);
        if(reply)require(selected()==line);
        if(owner!=null)require(owner==selected());
        boolean english=lang.equals("en-US");
        boolean firstEnglish=mode==Mode.EN || mode==Mode.EN_ZH;
        int nextPart=bilingual() && firstEnglish!=english?1:0;
        String once=!bilingual() && firstEnglish!=english?lang:"";
        return new Player(book,scene,mode,reply?Phase.REPLY:owner!=null?Phase.REACTION:Phase.NARRATE,id,nextPart,history,position,once);
    }
    public Line teasingChoice(){
        for(String label:Arrays.asList("挑逗","俏皮")){
            for(Line option:scene.choices)
                if(label.equals(scene.styles.get(option.id)))return option;
        }
        return null;
    }
    // Swipe uses an already committed answer first. Never guess an unlabeled branch.
    Player skipToExit(boolean preferTeasing){
        if(scene.end)return this;
        Line answer=selected();
        if(answer==null && preferTeasing)answer=teasingChoice();
        if(answer==null && scene.choices.size()==1)answer=scene.choices.get(0);
        if(answer==null)return phase==Phase.WAIT?this:at(Phase.WAIT,"",0);
        return at(Phase.DELAY,answer.id,0);
    }
    Player restartScene(){
        return enter(book,scene,mode,history);
    }
    /** Explicit user selection can interrupt narration or replace a pending answer. */
    public Player pickNow(String id){
        if(scene.end || !scene.choices.contains(scene.find(id)))return this;
        return at(Phase.REPLY,id,0);
    }
    public Player choose(String id){
        if(phase!=Phase.WAIT || !scene.choices.contains(scene.find(id)))return this;
        return at(Phase.REPLY,id,0);
    }
    // Previewing an option never selects it. Keep the option and language in the
    // normal checkpoint so pause, screen-off playback and restore use the same cursor.
    Player autoSpoken(boolean preferTeasing){
        Player next=spoken();
        if(next.phase!=Phase.WAIT)return next;
        if(phase==Phase.NARRATE)return at(Phase.OPTION,scene.choices.get(0).id,0);
        if(phase==Phase.OPTION && preferTeasing){
            Line answer=teasingChoice();
            if(answer!=null)return afterReply(answer.id);
        }
        return next;
    }
    private Player afterReply(String id){
        Line r=scene.reactions.get(id);
        return r==null?at(Phase.DELAY,id,0):at(Phase.REACTION,r.id,0);
    }
    /** Use onDone only. Never invoke on cancellation, lookup, pause, or error. */
    public Player spoken(){
        if(!speaking())return this;
        if(book.paste!=null){
            Line line=scene.find(lineId);
            if(bilingual() && part==0 && !line.en.isEmpty() && !line.zh.isEmpty())return at(phase,lineId,1);
            return paragraphFrom(book,mode,line.number);
        }
        if(bilingual() && part==0)return at(phase,lineId,1);
        if(phase==Phase.OPTION){
            int next=scene.choices.indexOf(scene.find(lineId))+1;
            return next<scene.choices.size()?at(Phase.OPTION,scene.choices.get(next).id,0):at(Phase.WAIT,"",0);
        }
        if(phase==Phase.REPLY)return afterReply(lineId);
        if(phase==Phase.REACTION)return at(Phase.DELAY,selected().id,0);
        int next=scene.lines.indexOf(scene.find(lineId))+1;
        if(next<scene.lines.size())return at(Phase.NARRATE,scene.lines.get(next).id,0);
        return at(scene.end?Phase.END:Phase.WAIT,"",0);
    }
    /** Call only after the scheduled 1000 ms delay is complete. */
    public Player elapsed(){
        if(phase!=Phase.DELAY)return this;
        List<String> stack=new ArrayList<>(history);
        if(stack.size()>=200)stack.remove(0);
        stack.add(scene.id);
        return enter(book,book.scenes.get(scene.find(lineId).target),mode,stack);
    }
    public Player back(){
        if(selected()!=null)return at(Phase.WAIT,"",0);
        if(history.isEmpty())return invalidate();
        List<String> stack=new ArrayList<>(history);
        Scene prev=book.scenes.get(stack.remove(stack.size()-1));
        return new Player(book,prev,mode,Phase.WAIT,"",0,stack);
    }
    /** Replace current instance synchronously BEFORE stopping audio or cancelling a delay. */
    public Player invalidate(){return new Player(book,scene,mode,phase,lineId,part,history,offset,overrideLanguage);}
    public Player changeMode(Mode m){
        if(book.paste!=null){
            Player next=paragraphFrom(book,m,phase==Phase.END?0:paragraphIndex());
            return next.phase==Phase.END?enter(book,scene,m,history):next;
        }
        return new Player(book,scene,m,phase,lineId,0,history);
    }
    /** Store under a stable book key, alongside the source revision. Only IDs, no user text. */
    public String save(){
        StringBuilder out=new StringBuilder("1|").append(scene.id).append('|').append(phase)
            .append('|').append(lineId).append('|').append(part);
        if(offset!=0 || !overrideLanguage.isEmpty())out.append(':').append(offset).append(':').append(overrideLanguage);
        out.append('|').append(mode);
        for(String id:history)out.append('|').append(id);
        return out.toString();
    }
    /** Restore only when source revision matches. Caller handles mismatch explicitly. */
    public static Player restore(Script book,String saved){
        String[] p=saved.split("\\|",-1);
        require(p.length>=6 && p.length<=206 && p[0].equals("1"));
        String[] location=p[4].split(":",-1);
        require(location.length==1 || location.length==3);
        return new Player(book,book.scenes.get(p[1]),Mode.valueOf(p[5]),Phase.valueOf(p[2]),
            p[3],Integer.parseInt(location[0]),Arrays.asList(p).subList(6,p.length),
            location.length==3?Integer.parseInt(location[1]):0,location.length==3?location[2]:"");
    }
}
