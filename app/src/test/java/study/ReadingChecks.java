package study;

import java.util.List;

public final class ReadingChecks {
    private static int count;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("failed cue check " + (count+1));
        count++;
    }
    private static void reject(Runnable bad) {
        try { bad.run(); throw new AssertionError("accepted invalid seek"); }
        catch(IllegalArgumentException expected) { count++; }
    }
    public static void main(String[] args) {
        String raw="🎧 **I’m**   going to get\nback to you, _not_ you.";
        ReadingText r=new ReadingText(raw,0);
        check(r.speech.equals("I’m going to get back to you, not you."));
        check(r.highlight(0,1).text(raw).equals("I’m"));
        check(r.highlight(-1,0)==null && r.highlight(0,999)==null);
        int last=r.speech.lastIndexOf("you");
        check(r.highlight(last,last+3).start==raw.lastIndexOf("you"));
        int get=raw.indexOf("get"),you=raw.indexOf("you");
        List<English.Span> words=English.words(raw);
        check(ReadingText.selection(words,get,you).text(raw).equals("get\nback to you"));
        check(ReadingText.selection(words,you,get).text(raw).equals("get\nback to you"));
        check(ReadingText.selection(words,0,get)==null);
        ReadingText rest=new ReadingText(raw,get);
        check(rest.speech.startsWith("get back"));
        check(rest.highlight(0,3).start==get);
        check(rest.highlight(4,8).text(raw).equals("back"));
        String src="=== 幕ID: s ===\n[背景] {bg} A **test** today. | 练习\nNPC: {q} Tell me more. | 说来听听。\n"
            +"> {a} All right. | 行。 -> end\n=== 幕ID: end ===\nNPC: {bye} See you. | 再见。\n[结束]";
        Progress p=Progress.start("demo",src,Player.Mode.EN_ZH);
        Progress q=p.seek("q","en-US",5);
        check(q.player.text().substring(q.player.offset).equals("me more."));
        check(Progress.restore("demo",src,q.save()).player.offset==5);
        check(q.invalidate().player.offset==5);
        check(q.spoken().player.offset==0 && q.spoken().player.language().equals("zh-CN"));
        Progress wait=q.spoken().spoken();
        check(wait.player.phase==Player.Phase.WAIT);
        reject(()->wait.seek("a","en-US",0));
        reject(()->q.seek("q","en-US",-1));
        reject(()->q.seek("q","en-US",90));
        check(wait.seek("bg","zh-CN",0).spoken().player.lineId.equals("q"));
        Progress reply=wait.choose("a").seek("a","en-US",4);
        check(reply.player.phase==Player.Phase.REPLY && reply.player.offset==4);
        Progress end=reply.spoken().spoken().elapsed();
        check(end.player.scene.id.equals("end") && end.route.size()==1);
        check(end.seek("bye","zh-CN",0).spoken().player.phase==Player.Phase.END);
        check(end.back().player.phase==Player.Phase.WAIT);
        Progress once=p.changeMode(Player.Mode.ZH).seek("bg","en-US",4);
        check(Progress.restore("demo",src,once.save()).player.language().equals("en-US"));
        check(once.spoken().player.language().equals("zh-CN"));
        check(once.spoken().player.lineId.equals("q"));
        check(p.changeMode(Player.Mode.ZH_EN).seek("bg","en-US",4).spoken().player.lineId.equals("q"));
        System.out.println("Reading PASS: "+count+" assertions");
    }
}
