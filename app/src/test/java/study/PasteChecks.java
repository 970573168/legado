package study;

import java.util.*;
import static study.Player.*;

final class PasteChecks {
    private static int count;
    private static final String KEY="paste-local";
    private static void ok(boolean value){
        if(!value)throw new AssertionError("paste check "+(count+1));
        count++;
    }
    private static Progress start(String src,Mode mode){return Progress.start(KEY,src,mode);}
    private static List<String> queue(String src,Mode mode){
        List<String> heard=new ArrayList<>();
        Progress p=start(src,mode);
        while(p.player.speaking()){
            ok(!p.player.text().isEmpty() && heard.size()<128);
            Player c=p.player;
            int off=c.language().equals("en-US")?PastedText.speechStart(c.scene.find(c.lineId)):0;
            heard.add(new ReadingText(c.text(),off).speech);
            p=Progress.restore(KEY,src,p.save()).autoSpoken(true);
        }
        ok(p.player.phase==Phase.END && p.route.isEmpty() && p.readingLabel().endsWith("已读完"));
        return heard;
    }
    static void run(){
        String src="**1. check in**  \r\n办理入住  \r\n\r\n情境：已到酒店。\r\n"
            +"We’ll check in at noon.\n我们中午 check in。\n\n"
            +"**2. step in**\n介入\n情境：帮忙。\nShe stepped in.\n她出手了。";
        Progress first=start(src,Mode.EN);
        ok(first.player.book.paste!=null && first.player.scene.choices.isEmpty());
        ok(first.player.book.title.equals("check in") && first.player.scene.lines.size()==4);
        ok(first.player.scene.lines.get(0).role.equals("heading"));
        ok(first.player.scene.lines.get(0).zh.equals("办理入住\n情境：已到酒店。"));
        ok(queue(src,Mode.EN).equals(Arrays.asList("check in","We’ll check in at noon.","step in","She stepped in.")));
        ok(queue(src,Mode.ZH).equals(Arrays.asList("办理入住 情境：已到酒店。","我们中午 check in。","介入 情境：帮忙。","她出手了。")));
        ok(queue(src,Mode.EN_ZH).get(1).equals("办理入住 情境：已到酒店。"));
        ok(queue(src,Mode.ZH_EN).get(1).equals("check in"));
        Progress sought=first.seek("p2","en-US",6);
        Progress restored=Progress.restore(KEY,src,sought.save());
        ok(restored.player.text().substring(restored.player.offset).equals("check in at noon."));
        ok(restored.paragraph(2).player.paragraphIndex()==2);
        ok(restored.paragraph(2).spoken().player.lineId.equals("p4"));
        ok(first.paragraph(3).spoken().paragraph(0).player.lineId.equals("p1"));
        String one="# Hello\n\n> I won't leave | 我不会走。\n\nSee you.\n[结束]";
        ok(queue(one,Mode.EN).equals(Arrays.asList("Hello","I won't leave","See you.")));
        ok(queue(one,Mode.ZH).size()==2);
        ok(queue(one,Mode.ZH_EN).get(0).equals("Hello"));
        String mixed="说明：测试。\n英文：A short sentence.\n一个短句。\nA second line.\nBilingual — 双语";
        ok(queue(mixed,Mode.EN).equals(Arrays.asList("A short sentence.","A second line.","Bilingual")));
        ok(queue(mixed,Mode.ZH_EN).size()==6);
        ok(start("一个中文段落。",Mode.EN).player.mode==Mode.ZH);
        ok(start("This is ordinary text.",Mode.ZH).player.mode==Mode.EN);
        ok(start("A | B -> keep\n=== 幕ID: injected ===",Mode.EN).player.scene.choices.isEmpty());
        ok(queue("First.\nAnother sentence.",Mode.EN_ZH).size()==2);
        StringBuilder many=new StringBuilder();
        for(int i=0;i<80;i++)many.append("Section ").append(i).append("\n");
        ok(start(many.toString(),Mode.EN).paragraph(PastedText.PAGE_SIZE).player.text().equals("Section 32"));
        StringBuilder huge=new StringBuilder("A");
        for(int i=0;i<4000;i++)huge.append("😄");
        StringBuilder joined=new StringBuilder();
        for(Script.Line line:start(huge.toString(),Mode.EN).player.scene.lines){
            ok(line.en.length()<=1500 && !Character.isLowSurrogate(line.en.charAt(0)));
            joined.append(line.en);
        }
        ok(joined.toString().equals(huge.toString()));
        try{start("   \n  ",Mode.EN);throw new AssertionError("empty");}
        catch(IllegalArgumentException expected){ok(true);}
        System.out.println("Paste PASS: "+count+" assertions");
    }
    public static void main(String[] args){run();}
}
