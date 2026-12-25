package study;
public class LooseChecks {
    private static int count;
    static void ok(boolean x){if(!x)throw new AssertionError("case "+count);count++;}
    static void reject(String s,String message){
        try {Script.parse(s);throw new AssertionError("expected "+message);}
        catch(IllegalArgumentException e){ok(e.getMessage().contains(message));}
    }
    public static void main(String[] args){
        String src="```plaintext\r\n[剧本ID: sample]\n[标题: 练习]\n=== 幕ID: intro ===\n"
            +"[背景] {bg} It's late. | 很晚了。\nNPC(Sam): {q} Need help? | 需要帮忙吗？\n"
            +"> {yes} Sure. | 好。 -> end\n=== 幕ID: end ===\nNPC: {bye} Bye. | 再见。\n[结束]\n```";
        Script b=Script.parse(src);
        ok(b.scenes.size()==2 && b.first().choices.size()==1);
        ok(b.first().lines.get(0).number==5 && !b.repairSummary.isEmpty());
        ok(b.warnings.isEmpty());
        ok(Script.parse(src.replace("```plaintext","~~~markdown")).scenes.size()==2);
        String s=src.replace("[背景]","【旁白】：").replace("幕ID:","幕 id：").replace("NPC(Sam): {q}","npc （Sam）： ｛ q ｝")
            .replace("Need help? | 需要","Need\nhelp? ｜\n需要").replace("-> end","\n⇒ end");
        Script.Line q=Script.parse(s).first().lines.get(1);
        ok(q.id.equals("q") && q.en.equals("Need help?") && q.zh.equals("需要帮忙吗？"));
        ok(Script.parse(s).first().choices.get(0).target.equals("end"));
        reject(src.replace("-> end","-> missing"),"第 7 行");
        reject(src.replace("{q}","{bg}"),"行 ID 重复");
        reject(src.replace(" | 很晚了。",""),"第 5 行");
        reject(src.replace("[结束]",""),"请添加选项");
        reject(src.replace("[结束]","[未知]"),"原文：");
        Progress p=Progress.start("test",src,Player.Mode.EN).spoken().spoken().choose("yes").spoken().elapsed();
        ok(Progress.restore("test",src,p.save()).player.scene.id.equals("end"));
        System.out.println("Loose PASS: "+count+" assertions");
    }
}
