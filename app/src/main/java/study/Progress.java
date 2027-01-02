package study;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static study.Script.*;
import static study.Player.*;

/**
 * Immutable episode state for one local book. Keep bookKey independent of the
 * external script ID. Store save() atomically before publishing a transition.
 * Never mutate the parsed Script. Keep replay playback separate from this state.
 */
public final class Progress {
    public final Player player;
    public final String revision, warning;
    public final Set<String> visited, revealed;
    /** Completed jumps in order. A pending answer is stored in player.lineId. */
    public final List<String> route;
    private final Edition edition;

    /** Keep the old save until the reader explicitly accepts the suggestion. */
    public static final class Changed extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        public final Progress suggestion;
        private Changed(Progress p){
            super("剧本内容已变动，是否从「"+p.player.scene.id+"」幕首重新开始？");
            suggestion=p;
        }
    }

    private static void check(boolean ok){
        if(!ok)throw new IllegalArgumentException("存档损坏、版本不支持或不属于这本书");
    }

    private static String digest(String value){
        try {
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out=new StringBuilder(64);
            for(byte b:bytes)out.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
            return out.toString();
        } catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }

    private static final class Edition {
        final String key, revision, id;
        final Script book;
        final Map<String,String> signatures=new HashMap<>();
        final Set<String> anonymous=new HashSet<>();
        Edition(String bookKey,String source){
            check(bookKey!=null && !bookKey.trim().isEmpty() && source!=null);
            key=digest(bookKey);revision=digest(source);
            book=bookKey.startsWith(PastedText.KEY_PREFIX)?PastedText.parse(source):Script.parse(source);
            id=book.id==null?"":book.id;
            for(Scene scene:book.scenes.values()){
                StringBuilder value=new StringBuilder();
                for(List<Line> lines:Arrays.asList(scene.lines,scene.choices,new ArrayList<>(scene.reactions.values()))){
                    for(Line line:lines){
                        if(line.id.startsWith("@"))anonymous.add(scene.id);
                        for(String part:Arrays.asList(line.id,line.role,line.en,line.zh,line.target==null?"":line.target))
                            value.append(part.length()).append(':').append(part);
                    }
                }
                signatures.put(scene.id,digest(value.toString()));
            }
        }
    }

    private Progress(Edition e,Player p,Set<String> visits,Set<String> reveals,List<String> jumps,String warning){
        edition=e;revision=e.revision;player=p;this.warning=warning;
        visited=visits;revealed=reveals;route=jumps;
    }
    private static Set<String> plus(Set<String> set,String id){
        if(set.contains(id))return set;
        Set<String> result=new LinkedHashSet<>(set);
        result.add(id);return Collections.unmodifiableSet(result);
    }
    public static Progress start(String bookKey,String source,Mode mode){
        Edition e=new Edition(bookKey,source);
        Player p=Player.start(e.book,mode);
        return new Progress(e,p,Collections.singleton(p.scene.id),Collections.<String>emptySet(),
                Collections.<String>emptyList(),"");
    }
    private Progress with(Player p){
        return player==p?this:new Progress(edition,p,visited,revealed,route,"");
    }
    public Progress seek(String id,String lang,int offset){return with(player.seek(id,lang,offset));}
    public Progress pickNow(String id){return with(player.pickNow(id));}
    public Progress choose(String choiceId){return with(player.choose(choiceId));}
    public Progress spoken(){return with(player.spoken());}
    public Progress autoSpoken(boolean preferTeasing){return with(player.autoSpoken(preferTeasing));}
    public Progress autoChoose(){
        if(player.phase!=Phase.WAIT)return this;
        Line answer=player.teasingChoice();
        return answer==null?this:choose(answer.id);
    }
    public Progress paragraph(int index){return with(player.paragraph(index));}
    public String sceneCounter(){
        return player.scene.ordinal+"/"+player.book.scenes.size();
    }
    public String readingLabel(){
        if(player.book.paste!=null)return "文本 · "+(player.paragraphIndex()+1)+"/"+player.scene.lines.size()+
            (player.phase==Phase.END?" · 已读完":"");
        return "第 "+sceneCounter()+" 幕 · 已看 "+visited.size()+" 幕"+
            (player.phase==Phase.END?" · 结局":"")+" · "+player.scene.id;
    }
    public Progress nextScene(boolean preferTeasing){
        Progress atExit=with(player.skipToExit(preferTeasing));
        return atExit.player.phase==Phase.DELAY?atExit.elapsed():atExit;
    }
    public Progress previousScene(){
        if(route.isEmpty())return this;
        Progress before=(player.selected()==null?this:back()).back();
        return before.with(before.player.restartScene());
    }
    public Progress changeMode(Mode mode){return with(player.changeMode(mode));}
    public Progress invalidate(){return with(player.invalidate());}
    public Progress reveal(String lineId){
        check(player.scene.find(lineId)!=null);
        Set<String> updated=plus(revealed,player.scene.id+"/"+lineId);
        return updated==revealed?this:new Progress(edition,player,visited,updated,route,"");
    }
    public Progress elapsed(){
        Player next=player.elapsed();
        if(next==player)return this;
        List<String> jumps=new ArrayList<>(route);
        jumps.add(player.scene.id+"/"+player.lineId);
        return new Progress(edition,next,plus(visited,next.scene.id),revealed,Collections.unmodifiableList(jumps),"");
    }
    private static String sceneOf(String jump){return jump.substring(0,jump.indexOf('/'));}
    private static String lineOf(String jump){return jump.substring(jump.indexOf('/')+1);}
    // Player keeps only the last 200 frames. The complete route survives long loops.
    private static String frames(List<String> jumps){
        StringBuilder out=new StringBuilder();
        for(int i=Math.max(0,jumps.size()-200);i<jumps.size();i++)out.append('|').append(sceneOf(jumps.get(i)));
        return out.toString();
    }
    public Progress back(){
        if(player.selected()!=null || route.isEmpty())return with(player.back());
        List<String> jumps=new ArrayList<>(route);
        String prev=sceneOf(jumps.remove(jumps.size()-1));
        Player p=Player.restore(edition.book,"1|"+prev+"|WAIT||0|"+player.mode+frames(jumps));
        return new Progress(edition,p,visited,revealed,Collections.unmodifiableList(jumps),"");
    }
    /** Include only the selected answers and the scenes they actually visited. */
    public List<Line> previousExchange(){
        if(route.isEmpty())return Collections.emptyList();
        String jump=route.get(route.size()-1);
        Scene s=edition.book.scenes.get(sceneOf(jump));
        Line c=s.find(lineOf(jump)), r=s.reactions.get(c.id);
        return r==null?Collections.singletonList(c):Arrays.asList(c,r);
    }
    public List<Line> replay(){
        List<Line> result=new ArrayList<>();
        for(String jump:route){
            Scene s=edition.book.scenes.get(sceneOf(jump));
            result.addAll(s.lines);
            result.add(s.find(lineOf(jump)));
            Line response=s.reactions.get(lineOf(jump));
            if(response!=null)result.add(response);
        }
        result.addAll(player.scene.lines);
        Line selected=player.selected();
        if(selected!=null){
            result.add(selected);
            Line response=player.scene.reactions.get(selected.id);
            if(response!=null && player.phase!=Phase.REPLY)result.add(response);
        }
        return Collections.unmodifiableList(result);
    }

    private static String join(Collection<String> ids){
        StringBuilder out=new StringBuilder();
        for(String id:ids){if(out.length()>0)out.append(',');out.append(id);}
        return out.toString();
    }
    private static List<String> list(String text){
        return text.isEmpty()?Collections.<String>emptyList():Arrays.asList(text.split(",",-1));
    }
    /** IDs from Script cannot contain commas, slash, pipe, colon or newlines.
     * Digest detects accidental damage; it does not authenticate untrusted input. */
    public String save(){
        List<String> scenes=new ArrayList<>();
        for(String id:visited)scenes.add(id+":"+edition.signatures.get(id));
        String body="study1\n"+edition.key+"\n"+edition.id+"\n"+revision+"\n"+player.save()
            +"\n"+join(scenes)+"\n"+join(revealed)+"\n"+join(route);
        return body+"\n"+digest(body);
    }

    public static Progress restore(String bookKey,String source,String saved){
        check(saved!=null);
        String[] data=saved.split("\n",-1);
        check(data.length==9 && data[0].equals("study1") && digest(saved.substring(0,saved.lastIndexOf('\n'))).equals(data[8]));
        Edition e=new Edition(bookKey,source);
        check(e.key.equals(data[1]) && e.id.equals(data[2]));
        boolean changed=!e.revision.equals(data[3]);
        String[] cursor=data[4].split("\\|",-1);
        check(cursor.length>=6 && cursor.length<=206 && cursor[0].equals("1"));
        String current=cursor[1];
        Mode mode=Mode.valueOf(cursor[5]);
        Set<String> oldVisits=new LinkedHashSet<>(), visits=new LinkedHashSet<>(), reliable=new HashSet<>();
        for(String pair:list(data[5])){
            int i=pair.indexOf(':'); check(i>0);
            String id=pair.substring(0,i);
            check(oldVisits.add(id));
            if(e.book.scenes.containsKey(id))visits.add(id);
            if(pair.substring(i+1).equals(e.signatures.get(id)) && !(changed && e.anonymous.contains(id)))reliable.add(id);
            else check(changed);
        }
        check(oldVisits.contains(current));
        Set<String> reveals=new LinkedHashSet<>();
        for(String key:list(data[6])){
            check(key.indexOf('/')>0);
            String id=sceneOf(key);
            check(oldVisits.contains(id));
            if(reliable.contains(id))check(e.book.scenes.get(id).find(lineOf(key))!=null && reveals.add(key));
        }
        List<String> jumps=list(data[7]);
        for(String key:jumps)check(key.indexOf('/')>0 && oldVisits.contains(sceneOf(key)));
        check(data[4].equals(joinCursor(cursor)+frames(jumps)));
        int valid=0;
        for(String jump:jumps){
            String id=sceneOf(jump);
            if(!reliable.contains(id))break;
            Line answer=e.book.scenes.get(id).find(lineOf(jump));
            String expected=valid+1==jumps.size()?current:sceneOf(jumps.get(valid+1));
            check(answer!=null && expected.equals(answer.target));
            valid++;
        }
        if(valid<jumps.size() || !reliable.contains(current)){
            check(changed);
            // Never cross a modified edge automatically. Retry at its source,
            // or roll back to the closest surviving predecessor.
            Scene restart;
            do{
                String id=valid==jumps.size()?current:sceneOf(jumps.get(valid));
                restart=e.book.scenes.get(id);
                if(restart!=null)break;
                if(valid==0){restart=e.book.first();break;}
                valid--;
            }while(true);
            List<String> prefix=Collections.unmodifiableList(new ArrayList<>(jumps.subList(0,valid)));
            visits.add(restart.id);
            Player p=Player.restore(e.book,"1|"+restart.id+"|NARRATE|"+restart.lines.get(0).id+"|0|"+mode+frames(prefix));
            throw new Changed(new Progress(e,p,Collections.unmodifiableSet(visits),Collections.unmodifiableSet(reveals),
                    prefix,"剧本已更新，已从可恢复的幕首开始"));
        }
        Player p=Player.restore(e.book,data[4]);
        return new Progress(e,p,Collections.unmodifiableSet(visits),Collections.unmodifiableSet(reveals),
                Collections.unmodifiableList(jumps),changed?"剧本已更新，已按幕和台词 ID 恢复":"");
    }
    private static String joinCursor(String[] cursor){
        return cursor[0]+"|"+cursor[1]+"|"+cursor[2]+"|"+cursor[3]+"|"+cursor[4]+"|"+cursor[5];
    }
}
