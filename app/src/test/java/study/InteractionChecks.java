package study;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import static study.Player.*;

final class InteractionChecks {
    static int count;
    static void ok(boolean ok){if(!ok)throw new AssertionError("interaction "+count);count++;}
    static String read(String name)throws Exception{
        return new String(Files.readAllBytes(Paths.get("src/main/assets/study_"+name)),StandardCharsets.UTF_8);
    }
    static Progress finishLine(Progress p){
        while(p.player.speaking())p=p.spoken();
        return p;
    }
    static void autoplay(String src){
        for(Mode mode:Mode.values()){
            Progress p=Progress.start("play",src,mode);
            while(p.player.phase==Phase.NARRATE)p=p.autoSpoken(true);
            Progress firstOption=p;
            String[] languages=mode==Mode.EN?new String[]{"en-US"}:mode==Mode.ZH?new String[]{"zh-CN"}:
                mode==Mode.EN_ZH?new String[]{"en-US","zh-CN"}:new String[]{"zh-CN","en-US"};
            for(String id:new String[]{"a","b","c"}){
                for(String lang:languages){
                    p=Progress.restore("play",src,p.save());
                    Player cursor=p.player;
                    ok(cursor.phase==Phase.OPTION && cursor.lineId.equals(id) && cursor.language().equals(lang));
                    Script.Line line=cursor.scene.find(id);
                    ok(cursor.text().equals(lang.equals("en-US")?line.en:line.zh));
                    ok(cursor.selected()==null && p.route.isEmpty() && p.autoChoose()==p);
                    ok(p.replay().size()==cursor.scene.lines.size());
                    p=p.autoSpoken(true);
                }
            }
            ok(p.player.phase==Phase.REACTION && p.player.lineId.equals("rb"));
            ok(p.player.selected().id.equals("b") && p.player.part==0);
            Progress jumped=finishLine(p).elapsed();
            ok(jumped.previousExchange().size()==2 && jumped.previousExchange().get(0).id.equals("b"));
            Progress manual=firstOption;
            while(manual.player.speaking())manual=manual.autoSpoken(false);
            ok(manual.player.phase==Phase.WAIT && manual.player.selected()==null);
            ok(firstOption.pickNow("c").player.phase==Phase.REPLY);
            ok(firstOption.nextScene(false).player.phase==Phase.WAIT);
            Progress end=jumped.nextScene(true);
            while(end.player.speaking())end=end.autoSpoken(true);
            ok(end.player.phase==Phase.END);
        }
        Progress untagged=Progress.start("untagged",src.replace("[挑逗]",""),Mode.EN);
        while(untagged.player.speaking())untagged=untagged.autoSpoken(true);
        ok(untagged.player.phase==Phase.WAIT && untagged.player.selected()==null);
        String simple="=== 幕ID: start ===\nNPC: {q} Ready? | 好了吗？\n> [俏皮] {a} Yes. | 好了。 -> last\n"
            +"=== 幕ID: last ===\nNPC: {end} Bye. | 再见。\n[结束]";
        Progress single=Progress.start("one",simple,Mode.EN).autoSpoken(true);
        ok(single.player.phase==Phase.OPTION && single.player.text().equals("Yes."));
        Progress delay=single.autoSpoken(true);
        ok(delay.player.phase==Phase.DELAY && delay.elapsed().player.scene.end);
    }
    public static void main(String[] args)throws Exception{
        String src=read("date.md"),prompt=read("prompt.txt");
        autoplay(src);
        Script example=Script.strict(prompt.substring(prompt.indexOf("[剧本ID:"),prompt.lastIndexOf("[结束]")+4));
        ok(example.first().reactions.size()==3 && example.warnings.isEmpty());
        ok(Script.parse(src.replace("回应(Maya):","回应（Maya）：").replace("->","⇒")).first().reactions.size()==3);
        for(String first:new String[]{"a","b","c"}){
            Progress wait=finishLine(Progress.start("test",src,Mode.EN_ZH));
            ok(wait.player.phase==Phase.WAIT && wait.player.book.hero.equals("Kai"));
            Progress reply=wait.choose(first);
            ok(reply.player.text().equals(reply.player.scene.find(first).en));
            Progress reaction=reply.spoken().spoken();
            ok(reaction.player.phase==Phase.REACTION && reaction.player.lineId.equals("r"+first));
            ok(reaction.back().save().equals(wait.save()));
            Progress sought=reaction.seek("r"+first,"en-US",1);
            Progress restored=Progress.restore("test",src,sought.save());
            ok(restored.player.offset==1 && restored.player.selected().id.equals(first));
            ok(restored.spoken().player.language().equals("zh-CN"));
            Progress next=finishLine(restored).elapsed();
            ok(next.player.scene.id.equals("s2") && next.previousExchange().get(1).id.equals("r"+first));
            ok(next.back().player.phase==Phase.WAIT);
            for(String second:new String[]{"a","b","c"}){
                Progress end=finishLine(finishLine(finishLine(next).choose(second)).elapsed());
                ok(end.player.phase==Phase.END && end.player.scene.id.equals("s3"));
                ok(end.previousExchange().get(1).id.equals("r"+second));
                ok(Progress.restore("test",src,end.save()).replay().size()==11);
            }
        }
        Progress first=Progress.start("auto",src,Mode.EN);
        ok(first.previousScene()==first && first.autoChoose()==first);
        Progress early=first.pickNow("a");
        ok(early.player.phase==Phase.REPLY && early.player.lineId.equals("a"));
        ok(first.pickNow("n1")==first && first.pickNow("none")==first);
        ok(early.pickNow("c").spoken().player.lineId.equals("rc"));
        Progress swapped=early.spoken().pickNow("b");
        ok(swapped.spoken().player.lineId.equals("rb"));
        ok(swapped.route.isEmpty() && swapped.nextScene(true).route.size()==1);
        ok(Progress.restore("auto",src,swapped.save()).player.selected().id.equals("b"));
        ok(finishLine(swapped).pickNow("a").nextScene(true).previousExchange().get(1).id.equals("ra"));
        Progress waiting=finishLine(first);
        Progress chosen=waiting.autoChoose();
        ok(chosen.player.phase==Phase.REPLY && chosen.player.lineId.equals("b"));
        ok(chosen.spoken().player.lineId.equals("rb"));
        Progress second=first.nextScene(true);
        ok(second.save().equals(finishLine(chosen).elapsed().save()));
        ok(second.previousScene().player.scene.id.equals("s1"));
        ok(second.previousScene().player.phase==Phase.NARRATE);
        ok(second.previousScene().route.isEmpty());
        ok(Progress.restore("auto",src,second.save()).previousExchange().get(1).id.equals("rb"));
        ok(first.nextScene(false).player.phase==Phase.WAIT);
        ok(waiting.choose("c").nextScene(true).previousExchange().get(0).id.equals("c"));
        ok(finishLine(second).choose("a").spoken().previousScene().player.scene.id.equals("s1"));
        Progress last=second.nextScene(true);
        ok(last.player.scene.end && last.nextScene(true)==last);
        ok(last.previousScene().player.scene.id.equals("s2"));
        Progress untagged=Progress.start("other",src.replace("[挑逗]",""),Mode.EN);
        ok(untagged.nextScene(true).player.phase==Phase.WAIT);
        ok(finishLine(untagged).autoChoose().player.phase==Phase.WAIT);
        Progress alt=Progress.start("other",src.replace("[挑逗] {b}","{b} 【挑逗】"),Mode.EN);
        ok(finishLine(alt).autoChoose().player.lineId.equals("b"));
        String line="Stay, stay! Let's go.";
        NaturalCue cue=new NaturalCue(line,0);
        ok(cue.estimate(0).start==0);
        ok(cue.exact(new English.Span(0,10))==null && !cue.hasTiming());
        ok(cue.estimate(500).start==6);
        ok(cue.exact(new English.Span(12,15)).text(line).equals("Let's"));
        ok(cue.estimate(5000)==null && cue.hasTiming());
        ok(NaturalCue.ends(line,6).size()==2 && NaturalCue.ends(line,12).size()==1);
        ok(new NaturalCue(line,6).estimate(0).start==6);
        System.out.println("Interaction PASS: "+count+" assertions");
    }
}
