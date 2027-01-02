package study;

import java.util.*;
import java.util.regex.*;

/** Pure JVM parser. All text is data. No HTML, paths, network or script execution. */
public final class Script {
    private static final String ID = "[A-Za-z0-9_.-]{1,96}";
    private static final Pattern HEADER = Pattern.compile("^===\\s*幕ID\\s*[:：]\\s*("+ID+")\\s*===$");
    private static final Pattern TAG = Pattern.compile("^\\[\\s*(剧本ID|标题|主角|BGM|音效)\\s*[:：]\\s*([^\\]]+)\\]$");
    private static final Pattern NPC = Pattern.compile("^NPC(?:\\s*[(（]([^()（）]+)[)）])?\\s*[:：]\\s*(.*)$");
    private static final Pattern STYLE = Pattern.compile("^[\\[【［](走心|真诚|情感|挑逗|俏皮|保守|含蓄)[\\]】］]\\s*");
    private static final Pattern KEY = Pattern.compile("^\\{("+ID+")\\}\\s*(.*)$");
    private static final Pattern TARGET = Pattern.compile("(?:->|→|－＞)\\s*("+ID+")$");
    public static final class Line {
        public final String id, role, en, zh, target;
        public final int number;
        Line(String id,String role,String en,String zh,String target,int n) {
            this.id=id; this.role=role; this.en=en; this.zh=zh; this.target=target; number=n;
        }
    }
    public static final class Scene {
        public final String id;
        public final List<Line> lines = new ArrayList<>(), choices = new ArrayList<>();
        public final List<String> sounds = new ArrayList<>();
        public String bgm;
        public final Map<String,Line> reactions = new LinkedHashMap<>();
        public final Map<String,String> styles = new LinkedHashMap<>();
        public Line owner(Line reaction) {
            if(reaction!=null)for(Line c:choices)if(reactions.get(c.id)==reaction)return c;
            return null;
        }
        public boolean end;
        public final int ordinal;
        Scene(String id,int ordinal){this.id=id;this.ordinal=ordinal;}
        public Line find(String key) {
            for(Line l:lines) if(l.id.equals(key)) return l;
            for(Line l:choices) if(l.id.equals(key)) return l;
            for(Line l:reactions.values()) if(l.id.equals(key)) return l;
            return null;
        }
    }
    public String id, title, hero;
    public final Map<String,Scene> scenes = new LinkedHashMap<>();
    public final List<String> warnings = new ArrayList<>();
    public Scene first(){return scenes.values().iterator().next();}
    public PastedText paste;
    Script(){}
    private static void check(boolean ok,int n,String why) {
        if(!ok) throw new IllegalArgumentException("第 "+n+" 行，"+why);
    }
    private static String[] splitPair(String s,int n) {
        StringBuilder buf=new StringBuilder();
        String en=null;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(c=='\\' && i+1<s.length() && "|｜\\".indexOf(s.charAt(i+1))>=0) {
                buf.append(s.charAt(++i));
            } else if(c=='|' || c=='｜'){
                check(en==null,n,"正文中的竖线请写成 \\|");
                en=buf.toString().trim(); buf.setLength(0);
            } else buf.append(c);
        }
        String zh=buf.toString().trim();
        check(en!=null && !en.isEmpty() && !zh.isEmpty(),n,"需要英文 | 中文");
        return new String[]{en,zh};
    }
    public String repairSummary="";
    public static Script parse(String input) {
        try { return strict(input); }
        catch (IllegalArgumentException badFormat) { return LooseScript.recover(input); }
    }
    static Script strict(String input) {
        Script book=new Script();
        Scene scene=null;
        int n=0;
        for(String raw:input.replaceFirst("^\\uFEFF","").split("\\r\\n|\\n|\\r")){
            n++;
            check(raw.length()<=16384,n,"单行过长，请拆行");
            String s=raw.replace('　',' ').trim();
            if(s.isEmpty() || s.startsWith("#"))continue;
            Matcher m=HEADER.matcher(s);
            if(m.matches()){
                if(scene!=null) validate(scene,n-1);
                String id=m.group(1);
                check(!book.scenes.containsKey(id),n,"幕 ID 重复 "+id);
                scene=new Scene(id,book.scenes.size()+1); book.scenes.put(id,scene); continue;
            }
            m=TAG.matcher(s);
            if(m.matches()){
                String key=m.group(1), val=m.group(2).trim();
                check(!val.isEmpty(),n,"空标签");
                if(key.equals("剧本ID")){
                    check(scene==null && book.id==null && val.matches(ID),n,"剧本 ID 非法或重复");
                    book.id=val;
                } else if(key.equals("主角")){
                    check(scene==null && book.hero==null,n,"主角应在首幕前且只出现一次");
                    book.hero=val;
                } else if(key.equals("标题")){
                    check(scene==null && book.title==null,n,"标题应在首幕前且只出现一次");
                    book.title=val;
                } else {
                    check(scene!=null && scene.lines.isEmpty() && !scene.end,n,"音效标签应放在幕开头");
                    if(key.equals("BGM")){check(scene.bgm==null,n,"重复 BGM");scene.bgm=val;}
                    else scene.sounds.add(val);
                }
                continue;
            }
            check(scene!=null && !scene.end,n,"需要新幕标题");
            if(s.equals("[结束]")){
                check(scene.choices.isEmpty(),n,"结局不能有选项");scene.end=true;continue;
            }
            String role, target=null;
            boolean reaction=s.startsWith("回应");
            if(reaction)s="NPC"+s.substring(2);
            String style=null;
            m=NPC.matcher(s);
            if(s.startsWith(">") || s.startsWith("＞")){
                role=book.hero==null?"我":book.hero;
                Matcher jump=TARGET.matcher(s);
                check(jump.find(),n,"缺少 -> 目标幕ID");
                target=jump.group(1);s=s.substring(1,jump.start()).trim();
                Matcher tag=STYLE.matcher(s);
                if(tag.find()){style=tag.group(1);s=s.substring(tag.end());}
            } else if(s.startsWith("[背景]")){
                role="背景";s=s.substring(4).trim();
            } else if(m.matches()){
                role=m.group(1)==null?"NPC":m.group(1).trim();s=m.group(2).trim();
                check(!role.isEmpty(),n,"角色名为空");
            } else throw new IllegalArgumentException("第 "+n+" 行，未知语法");
            check(reaction || target!=null || scene.choices.isEmpty(),n,"选项后的专属接话请写成 回应(角色):");
            check(!reaction || !scene.choices.isEmpty(),n,"回应应紧跟选项");
            m=KEY.matcher(s);
            String key;
            if(m.matches()){key=m.group(1);s=m.group(2);}
            else {key="@"+n;book.warnings.add("第 "+n+" 行未指定稳定 ID，修改文件后可能需要从幕首继续");}
            if(target!=null && style==null){
                Matcher tag=STYLE.matcher(s);
                if(tag.find()){style=tag.group(1);s=s.substring(tag.end());}
            }
            check(scene.find(key)==null,n,"本幕行 ID 重复 "+key);
            String[] pair=splitPair(s,n);
            Line line=new Line(key,role,pair[0],pair[1],target,n);
            if(reaction){
                Line choice=scene.choices.get(scene.choices.size()-1);
                check(!scene.reactions.containsKey(choice.id),n,"每个选项只写一条回应");
                scene.reactions.put(choice.id,line);
            }else{
                (target==null?scene.lines:scene.choices).add(line);
                if(style!=null)scene.styles.put(key,style);
            }
        }
        check(scene!=null,n,"找不到幕标题");
        validate(scene,n);
        for(Scene a:book.scenes.values()) for(Line c:a.choices)
            check(book.scenes.containsKey(c.target),c.number,"跳转目标不存在 "+c.target);
        Set<String> seen=new HashSet<>();
        Deque<Scene> todo=new ArrayDeque<>();todo.add(book.first());
        while(!todo.isEmpty()){
            Scene a=todo.removeFirst();
            if(seen.add(a.id))for(Line c:a.choices)todo.add(book.scenes.get(c.target));
        }
        boolean hasEnd=false;
        for(Scene a:book.scenes.values()){
            if(!seen.contains(a.id))book.warnings.add("无法到达 "+a.id);
            else if(a.end)hasEnd=true;
        }
        if(!hasEnd)book.warnings.add("没有可达的结局");
        return book;
    }
    private static void validate(Scene a,int n){
        check(!a.lines.isEmpty(),n,"空幕 "+a.id);
        check(a.end || !a.choices.isEmpty(),n,"请添加选项或 [结束] "+a.id);
    }
}
