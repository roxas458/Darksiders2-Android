package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
public class DataFormatTest {
    @Test public void detectsNsoByMagic() {
        assertEquals("NSO",DataFormat.identify("main",new byte[]{'N','S','O','0'},4));
    }
    @Test public void detectsWindowsCandidate() {
        assertEquals("Windows executable candidate",DataFormat.identify("game.exe",new byte[]{'M','Z'},2));
    }
    @Test public void detectsContainerWithoutOpeningIt() {
        assertEquals("Container (not supported)",DataFormat.identify("game.NSP",new byte[0],0));
    }
    @Test public void emptyFileIsUnknown() {
        assertEquals("Unknown",DataFormat.identify("main",new byte[0],0));
    }
}
