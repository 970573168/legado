package study;

public class WordChecks {
    private static int n;
    static void ok(boolean b){if(!b)throw new AssertionError("word "+n);n++;}
    public static void main(String[] args){
        String s="🎧 I’m on-call,again! 3.14 times... again.";
        WordTrack t=new WordTrack(s,0);
        ok(t.size()==6);
        ok(t.word(0).equals("I’m"));
        ok(t.word(1).equals("on-call"));
        ok(t.word(2).equals("again"));
        ok(t.word(3).equals("3.14"));
        ok(t.at(5).start==s.lastIndexOf("again"));
        for(int i=0;i<t.size();i++){
            WordTrack rest=new WordTrack(s,t.at(i).start);
            ok(rest.size()==t.size()-i && rest.at(0).start==t.at(i).start && rest.word(0).equals(t.word(i)));
        }
        ok(WordTrack.term(" get  back\nto me  ").equals("get back to me"));
        ok(WordTrack.term("again").equals("again"));
        ok(new WordTrack("... !",0).size()==0);
        System.out.println("Word PASS: "+n+" assertions");
    }
}
