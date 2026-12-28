package study;

import java.util.*;
import static study.Player.*;
import static study.Progress.*;

public final class ProgressChecks {
    private static final String KEY="本地书/42";
    private static final String SRC="[剧本ID: story]\n=== 幕ID: start ===\nNPC: {q} Hi! | 你好！\n"
            +"> {a} Ask | 问 -> left\n> {b} Clarify | 确认 -> right\n"
            +"=== 幕ID: left ===\nNPC: {q} What? | 什么？\n> {go} OK | 好 -> end\n"
            +"=== 幕ID: right ===\nNPC: {q} Sure? | 确定？\n> {go} Yes | 是 -> end\n"
            +"=== 幕ID: end ===\nNPC: {bye} Bye | 再见\n[结束]\n";
    private static int count;
    private static void ok(boolean value){if(!value)throw new AssertionError("failed "+(count+1));count++;}
    private static Progress speak(Progress p){while(p.player.speaking())p=p.spoken();return p;}
    private static Progress reload(Progress p){
        Progress q=restore(KEY,SRC,p.save());ok(q.save().equals(p.save()));return q;
    }
    private static void reject(Runnable r){
        try{r.run();throw new AssertionError("accepted bad save");}
        catch(Changed ex){throw new AssertionError("unexpected recovery");}
        catch(IllegalArgumentException expected){count++;}
    }
    private static Progress change(String source,Progress p){
        try{restore(KEY,source,p.save());throw new AssertionError("unexpected jump");}
        catch(Changed c){count++;return restore(KEY,source,c.suggestion.save());}
    }
    public static void main(String[] args){
        Progress first=start(KEY,SRC,Mode.EN_ZH);
        ok(first.sceneCounter().equals("1/4"));
        Progress direct=reload(first.pickNow("b").nextScene(false));
        ok(direct.sceneCounter().equals("3/4") && direct.visited.size()==2);
        ok(direct.readingLabel().equals("第 3/4 幕 · 已看 2 幕 · right"));
        Progress previous=reload(direct.previousScene());
        ok(previous.sceneCounter().equals("1/4") && previous.visited.size()==2);
        ok(previous.previousScene()==previous);
        Progress another=reload(previous.pickNow("a").nextScene(false));
        ok(another.sceneCounter().equals("2/4") && another.visited.size()==3);
        Progress finalScene=reload(another.nextScene(false));
        ok(finalScene.sceneCounter().equals("4/4") && finalScene.nextScene(true)==finalScene);
        ok(finalScene.previousScene().sceneCounter().equals("2/4"));
        Progress cn=reload(first.spoken());
        ok(cn.player.part==1 && cn.player.text().equals("你好！"));
        Progress wait=reload(cn.reveal("q").spoken());
        ok(wait.player.phase==Phase.WAIT && wait.revealed.contains("start/q"));
        Progress reply=reload(wait.choose("a"));
        ok(reply.choose("b")==reply && reply.replay().get(1).id.equals("a"));
        ok(reply.back().save().equals(wait.save()));
        Progress delay=reload(speak(reply));
        ok(delay.player.phase==Phase.DELAY && delay.back().save().equals(wait.save()));
        Progress left=reload(delay.elapsed().reveal("q"));
        ok(left.route.equals(Arrays.asList("start/a")) && left.revealed.size()==2);
        Progress back=reload(left.back());
        ok(back.route.isEmpty() && back.visited.size()==2 && back.revealed.size()==2);
        Progress right=reload(speak(back.choose("b")).elapsed());
        Progress ending=reload(speak(speak(speak(right).choose("go")).elapsed()));
        ok(ending.player.phase==Phase.END && ending.visited.size()==4);
        ok(ending.route.equals(Arrays.asList("start/b","right/go")));
        String before=ending.save();
        List<Script.Line> play=ending.replay();
        ok(play.size()==5 && play.get(1).en.equals("Clarify") && play.get(3).en.equals("Yes"));
        ok(ending.save().equals(before) && ending.back().back().route.isEmpty());
        reject(()->restore("other",SRC,before));
        reject(()->restore(KEY,SRC.replace("story","another"),before));
        reject(()->restore(KEY,SRC,before.replace("right/go","left/go")));
        reject(()->restore(KEY,SRC,before.substring(1)));
        reject(()->restore(KEY,SRC,null));
        reject(()->first.reveal("unknown"));
        String insert=SRC.replace("=== 幕ID: left", "=== 幕ID: intro ===\nNPC: {x} Hi | 嗨\n[结束]\n=== 幕ID: left");
        Progress migrated=restore(KEY,insert,before);
        ok(!migrated.warning.isEmpty() && migrated.player.phase==Phase.END && migrated.route.equals(ending.route));
        Progress modified=change(SRC.replace("Sure?","Are you sure?"),ending);
        ok(modified.player.scene.id.equals("right") && modified.player.phase==Phase.NARRATE && modified.route.size()==1);
        Progress newTarget=change(SRC.replace("-> right","-> left"),delay);
        ok(newTarget.player.scene.id.equals("start") && newTarget.route.isEmpty());
        Progress oldEnd=change(SRC.replace("> {go} Yes | 是 -> end","[结束]"),ending);
        ok(oldEnd.player.scene.end && oldEnd.back().player.phase==Phase.WAIT);
        String anonymous=SRC.replace("{q} ","");
        Progress p=start(KEY,anonymous,Mode.EN).spoken();
        ok(restore(KEY,anonymous,p.save()).player.phase==Phase.WAIT);
        ok(change("# moved\n"+anonymous,p).player.phase==Phase.NARRATE);
        String loop=SRC.replace("-> left","-> start");
        p=start(KEY,loop,Mode.EN).spoken();
        for(int i=0;i<205;i++)p=p.choose("a").spoken().elapsed().spoken();
        p=restore(KEY,loop,p.save());
        ok(p.route.size()==205 && p.player.history.size()==200 && p.replay().size()==411);
        for(int i=0;i<205;i++)p=p.back();
        ok(p.route.isEmpty() && p.player.history.isEmpty() && p.visited.size()==1);
        ok(p.invalidate().player!=p.player && p.changeMode(Mode.ZH).player.mode==Mode.ZH);
        System.out.println("Progress PASS: "+count+" assertions");
    }
}
