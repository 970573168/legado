package io.legado.app.study;

import android.media.AudioFormat;
import android.speech.tts.*;

/** Test APK only. Drive Android's real TTS queue with 900 ms of silence per utterance. */
public class TimingTestEngine extends TextToSpeechService {
    @Override protected String[] onGetLanguage(){return new String[]{"eng","USA",""};}
    @Override protected int onIsLanguageAvailable(String lang,String country,String variant){
        return TextToSpeech.LANG_COUNTRY_AVAILABLE;
    }
    @Override protected int onLoadLanguage(String lang,String country,String variant){
        return TextToSpeech.LANG_COUNTRY_AVAILABLE;
    }
    @Override protected void onStop(){}
    @Override protected void onSynthesizeText(SynthesisRequest request,SynthesisCallback out){
        android.util.Log.i("StudyTestEngine","Speech rate "+request.getSpeechRate());
        // Report only fixed demo cues, never arbitrary input text.
        String phrase=request.getCharSequenceText().toString().trim();
        if(phrase.startsWith("I've got ten minutes"))android.util.Log.i("StudyTestEngine","DemoCue A");
        if(phrase.startsWith("Why?"))android.util.Log.i("StudyTestEngine","DemoCue B");
        if(phrase.startsWith("I've got time"))android.util.Log.i("StudyTestEngine","DemoCue C");
        if(phrase.startsWith("Oh, absolutely"))android.util.Log.i("StudyTestEngine","DemoCue R");
        if(out.start(16000, AudioFormat.ENCODING_PCM_16BIT,1)!=TextToSpeech.SUCCESS)return;
        byte[] buffer=new byte[Math.min(1600,out.getMaxBufferSize())];
        for(int left=28800;left>0;left-=buffer.length){
            if(out.audioAvailable(buffer,0,Math.min(buffer.length,left))!=TextToSpeech.SUCCESS)return;
        }
        out.done();
    }
}
