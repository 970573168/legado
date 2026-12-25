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
    public enum Phase { NARRATE, WAIT, REPLY, DELAY, END }
    public final Script book;
    public final Scene scene;
    public final Phase phase;
    public final Mode mode;
    public final String lineId;
    public final int part;
    public final List<String> history;
    private Player(Script b,Scene s,Mode m,Phase p,String key,int part,List<String> history){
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
            case REPLY:case DELAY:require(scene.choices.contains(scene.find(lineId)));break;
            case WAIT:case END:require(lineId.isEmpty() && scene.end==(phase==Phase.END));break;
        }
        for(String id:history)require(book.scenes.containsKey(id));
    }
    private boolean bilingual(){return mode==Mode.EN_ZH || mode==Mode.ZH_EN;}
    public boolean speaking(){return phase==Phase.NARRATE || phase==Phase.REPLY;}
    public String language(){
        if(!speaking())return "";
        return ((mode==Mode.EN || mode==Mode.EN_ZH)==(part==0))?"en-US":"zh-CN";
    }
    public String text(){
        if(!speaking())return "";
        Line l=scene.find(lineId);
        return language().equals("en-US")?l.en:l.zh;
    }
    public static Player start(Script b,Mode m){return enter(b,b.first(),m,Collections.<String>emptyList());}
    private static Player enter(Script b,Scene s,Mode m,List<String> stack){
        return new Player(b,s,m,Phase.NARRATE,s.lines.get(0).id,0,stack);
    }
    private Player at(Phase p,String key,int i){return new Player(book,scene,mode,p,key,i,history);}
    public Player choose(String id){
        if(phase!=Phase.WAIT || !scene.choices.contains(scene.find(id)))return this;
        return at(Phase.REPLY,id,0);
    }
    /** Use onDone only. Never invoke on cancellation, lookup, pause, or error. */
    public Player spoken(){
        if(!speaking())return this;
        if(bilingual() && part==0)return at(phase,lineId,1);
        if(phase==Phase.REPLY)return at(Phase.DELAY,lineId,0);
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
        if(phase==Phase.REPLY || phase==Phase.DELAY)return at(Phase.WAIT,"",0);
        if(history.isEmpty())return invalidate();
        List<String> stack=new ArrayList<>(history);
        Scene prev=book.scenes.get(stack.remove(stack.size()-1));
        return new Player(book,prev,mode,Phase.WAIT,"",0,stack);
    }
    /** Replace current instance synchronously BEFORE stopping audio or cancelling a delay. */
    public Player invalidate(){return at(phase,lineId,part);}
    public Player changeMode(Mode m){return new Player(book,scene,m,phase,lineId,0,history);}
    /** Store under a stable book key, alongside the source revision. Only IDs, no user text. */
    public String save(){
        StringBuilder out=new StringBuilder("1|").append(scene.id).append('|').append(phase)
            .append('|').append(lineId).append('|').append(part).append('|').append(mode);
        for(String id:history)out.append('|').append(id);
        return out.toString();
    }
    /** Restore only when source revision matches. Caller handles mismatch explicitly. */
    public static Player restore(Script book,String saved){
        String[] p=saved.split("\\|",-1);
        require(p.length>=6 && p.length<=206 && p[0].equals("1"));
        return new Player(book,book.scenes.get(p[1]),Mode.valueOf(p[5]),Phase.valueOf(p[2]),
            p[3],Integer.parseInt(p[4]),Arrays.asList(p).subList(6,p.length));
    }
}
