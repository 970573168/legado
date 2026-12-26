package study;

import java.util.*;
import java.util.regex.*;

/** Recover presentation mistakes only. Keep one slot per physical line for diagnostics and IDs. */
final class LooseScript {
    private static final Pattern FENCE = Pattern.compile("^(?:```+|~~~+)\\s*(?:plaintext|plain text|markdown|md|text|txt)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEAD = Pattern.compile("(?i)^(?:#{1,6}\\s*)?[=＝]{2,}\\s*幕\\s*ID\\s*[:：]\\s*([A-Za-z0-9_.-]+)\\s*[=＝]{2,}$");
    private static final Pattern META = Pattern.compile("(?i)^[【［\\[]\\s*(剧本\\s*ID|标题|主角|BGM|音效)\\s*[:：]\\s*(.+?)[】］\\]]$");
    private static final Pattern CUE = Pattern.compile("^[【［\\[]\\s*(背景|旁白|结束)\\s*[】］\\]]\\s*[:：]?\\s*");
    private static final Pattern ROLE = Pattern.compile("(?i)^npc\\s*(?=[（(:：])");
    private static final Pattern KEY = Pattern.compile("([｛{])\\s*([A-Za-z0-9_.-]+)\\s*[｝}]");
    private static final Pattern ARROW = Pattern.compile("(?:[-－–—=＝]+\\s*[>＞]|→|⇒|➜)\\s*([A-Za-z0-9_.-]+)$");
    private static final Pattern START = Pattern.compile("^(?:\\[背景\\]|(?:NPC|回应)(?:[（(][^）)]*[）)])?\\s*[:：]|>)");
    private static final Pattern ERROR = Pattern.compile("^第 (\\d+) 行");
    private static final Pattern BLOCK = Pattern.compile("^(?:#|=|＞|>|\\[|【|［|[-*_]{3,}$|```|~~~|回应|(?i:npc)\\b)");
    private static final Pattern DIVIDER = Pattern.compile("(?<!\\\\)[|｜]");

    private static String normalize(String line) {
        String s=line.replace('\u00a0',' ').replace('　',' ').replace("\u200b","").replace("\ufeff","").trim();
        if (s.isEmpty() || FENCE.matcher(s).matches()) return "";
        if (s.length()>4 && s.startsWith("**") && s.endsWith("**")) s=s.substring(2,s.length()-2).trim();
        Matcher m=HEAD.matcher(s);
        if(m.matches())return "=== 幕ID: "+m.group(1)+" ===";
        m=META.matcher(s);
        if(m.matches()){
            String tag=m.group(1);
            if(tag.startsWith("剧本"))tag="剧本ID";
            if(tag.equalsIgnoreCase("bgm"))tag="BGM";
            return "["+tag+": "+m.group(2)+"]";
        }
        m=CUE.matcher(s);
        if(m.find())s=(m.group(1).equals("结束")?"[结束]":"[背景]")+s.substring(m.end());
        s=ROLE.matcher(s).replaceFirst("NPC");
        if(s.startsWith("＞"))s=">"+s.substring(1);
        m=START.matcher(s);
        if(m.find()){
            String rest=s.substring(m.end()).trim();
            Matcher key=KEY.matcher(rest);
            if(key.lookingAt())rest=key.replaceFirst("{$2}");
            s=s.substring(0,m.end())+" "+rest;
        }
        if(s.startsWith(">"))s=ARROW.matcher(s).replaceFirst("-> $1");
        else if(ARROW.matcher(s).matches())s=ARROW.matcher(s).replaceFirst("-> $1");
        return s;
    }
    static Script recover(String source){
        String[] raw=source.split("\\r\\n|\\n|\\r",-1);
        String[] lines=new String[raw.length];
        int fences=0, joins=0, edits=0;
        for(int i=0;i<raw.length;i++){
            if(raw[i].length()>16384)throw new IllegalArgumentException("第 "+(i+1)+" 行，单行过长，请拆行");
            String s=raw[i].trim().isEmpty()?"":normalize(raw[i]);
            lines[i]=s;
            if(!s.equals(raw[i].trim())){
                if(s.isEmpty() && !raw[i].trim().isEmpty())fences++;
                else edits++;
            }
        }
        for(int i=0;i<lines.length;i++){
            if(!START.matcher(lines[i]).find())continue;
            StringBuilder unit=new StringBuilder(lines[i]);
            boolean option=lines[i].startsWith(">");
            for(int j=i+1;j<lines.length;j++){
                String next=lines[j];
                if(next.isEmpty() || BLOCK.matcher(next).find())break;
                boolean arrow=option && ARROW.matcher(next).matches();
                if(!arrow && DIVIDER.matcher(unit).find() && !endsWithPipe(unit))break;
                if(unit.length()+next.length()+1>16384)break;
                unit.append(' ').append(next);
                lines[j]="";
                joins++;
            }
            lines[i]=unit.toString();
        }
        StringBuilder out=new StringBuilder();
        for(String s:lines)out.append(s).append('\n');
        try{
            Script book=Script.strict(out.toString());
            book.repairSummary="已宽松匹配 · 忽略包装行 "+fences+"，调整格式 "+edits+"，合并换行 "+joins;
            return book;
        }catch(IllegalArgumentException e){
            Matcher m=ERROR.matcher(e.getMessage());
            if(!m.find())throw e;
            int i=Integer.parseInt(m.group(1))-1;
            if(i<0 || i>=raw.length)throw e;
            String sample=raw[i].trim();
            if(sample.length()>100)sample=sample.substring(0,100)+"…";
            throw new IllegalArgumentException(e.getMessage()+"\n原文："+sample,e);
        }
    }
    private static boolean endsWithPipe(StringBuilder text){
        char last=text.charAt(text.length()-1);
        return last=='|' || last=='｜';
    }
}
