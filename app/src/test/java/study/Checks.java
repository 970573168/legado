package study;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import static study.Player.*;
class Checks {
    static int count;
    static void ok(boolean cond){if(!cond)throw new AssertionError("failed "+(count+1));count++;}
    static void reject(Runnable r){try{r.run();throw new AssertionError("expected error");}catch(IllegalArgumentException expected){count++;}}
    static Player resume(Player p){Player q=restore(p.book,p.save());ok(q.save().equals(p.save()));return q;}
    static Player run(Player p){while(p.speaking())p=resume(p).spoken();return p;}
    public static void main(String[] args) throws Exception {
        String src=new String(Files.readAllBytes(Paths.get("src/main/assets/study_workshop.md")),StandardCharsets.UTF_8);
        Script b=Script.parse(src);
        ok(b.scenes.size()==6 && b.warnings.isEmpty());
        ok(b.first().bgm.equals("雨声"));
        String shortScript="\uFEFF=== 幕ID： a ===\r\nNPC（John）： X \\| Y ｜ 测试\n＞ OK ｜ 行 → b\n=== 幕ID: b ===\n[背景] Done. | 完成\n[结束]";
        Script alt=Script.parse(shortScript);
        ok(alt.first().lines.get(0).en.equals("X | Y"));
        ok(alt.first().choices.get(0).target.equals("b"));
        ok(alt.warnings.size()==3);
        reject(()->Script.parse(src.replace("-> check","-> lost")));
        reject(()->Script.parse(src.replace("幕ID: check","幕ID: start")));
        reject(()->Script.parse(src.replace("{ask}","{room}")));
        reject(()->Script.parse(src.replace("[结束]","")));
        reject(()->Script.parse(src.replace(" | 你正准备下班。","")));
        reject(()->Script.parse(src.replace(" | 你正准备下班。"," | 下班 | 天黑")));
        ok(!Script.parse(src.replace("-> keep","-> time")).warnings.isEmpty());
        Player p=start(b,Mode.EN_ZH);
        ok(p.language().equals("en-US") && p.text().startsWith("You're"));
        ok(p.choose("ask")==p);
        p=resume(p.spoken());
        ok(p.language().equals("zh-CN") && p.text().startsWith("你正"));
        ok(p.changeMode(Mode.EN).part==0);
        ok(start(b,Mode.ZH_EN).spoken().language().equals("en-US"));
        ok(start(b,Mode.ZH).spoken().lineId.equals("request"));
        p=resume(run(p));
        ok(p.phase==Phase.WAIT && p.spoken()==p && p.choose("bad")==p);
        Player old=p;
        p=p.choose("ask");
        ok(p.phase==Phase.REPLY && p.choose("clarify")==p && p.elapsed()==p);
        ok(p.back().save().equals(old.save()));
        Player delayed=resume(run(p));
        ok(delayed.phase==Phase.DELAY && delayed.back().phase==Phase.WAIT);
        Player invalidated=delayed.invalidate();
        ok(invalidated!=delayed && invalidated.save().equals(delayed.save()));
        p=resume(delayed.elapsed());
        ok(p.scene.id.equals("check") && p.elapsed()==p);
        ok(resume(p.back()).save().equals(old.save()));
        p=run(run(p).choose("promise")).elapsed();
        ok(resume(run(p)).phase==Phase.END);
        ok(resume(p).back().back().scene.id.equals("start"));
        Player other=run(old.choose("clarify")).elapsed();
        ok(other.scene.id.equals("time"));
        ok(run(run(other).choose("no")).elapsed().scene.id.equals("keep"));
        reject(()->restore(b,"1|lost|WAIT||0|EN"));
        reject(()->restore(b,"1|start|REPLY|room|0|EN"));
        reject(()->restore(b,"1|start|DELAY|ask|1|EN_ZH"));
        reject(()->restore(b,"1|start|END||0|EN"));
        String sample="中文提示：Mr. Smith paid $3.14. I’m going\nto check. 中文。Try e.g. coffee! 好。";
        java.util.List<English.Span> spans=English.sentences(sample);
        ok(spans.size()==3);
        ok(spans.get(0).text(sample).equals("Mr. Smith paid $3.14."));
        ok(spans.get(1).text(sample).equals("I’m going\nto check."));
        ok(spans.get(2).text(sample).equals("Try e.g. coffee!"));
        ok(English.words("I’m on-call. I can't.").size()==4);
        ok(English.words("I’m on-call. I can't.").get(1).end==11);
        ok(English.forSpeech("**I’m** going\nto check. 🎧").equals("I’m going to check."));
        ok(English.sentences("只有中文。123.45").isEmpty());
        ok(English.sentences("No.\n\nNext? Yes!").size()==3);
        String repeat="🎧你好Check now. Check now.";
        ok(English.sentences(repeat).get(1).contains(repeat.lastIndexOf("Check")));
        ok(!English.sentences(repeat).get(0).contains(repeat.lastIndexOf("Check")));
        ok(English.sentences("“Are you sure?” Yes.").size()==2);
        System.out.println("PASS: "+count+" assertions");
    }
}
