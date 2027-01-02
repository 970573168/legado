package study;

import org.junit.Test;

public final class EnglishStudyTest {
    @Test public void pastedText() { PasteChecks.run(); }
    @Test public void reactionsAndCues() throws Exception { InteractionChecks.main(new String[0]); }
    @Test public void isolatedWordsAndResumption() { WordChecks.main(new String[0]); }
    @Test public void looseMatching() { LooseChecks.main(new String[0]); }
    @Test public void wordTrackingAndSeeking() { ReadingChecks.main(new String[0]); }
    @Test public void parsingAndBilingualPlayback() throws Exception {
        Checks.main(new String[0]);
    }

    @Test public void checkpointRecoveryAndBranching() {
        ProgressChecks.main(new String[0]);
    }
}
