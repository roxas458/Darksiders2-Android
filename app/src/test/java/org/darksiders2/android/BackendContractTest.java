package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
public class BackendContractTest {
    @Test public void restrictsTargets() {
        assertTrue(BackendContract.supportedPackage("dev.eden.eden_emulator"));
        assertTrue(BackendContract.supportedPackage("dev.legacy.eden_emulator"));
        assertFalse(BackendContract.supportedPackage(null));
        assertFalse(BackendContract.supportedPackage("com.example.other"));
        String[] list=BackendContract.packages(); list[0]="com.example.other";
        assertFalse(BackendContract.supportedPackage(list[0]));
        assertEquals("application/octet-stream",BackendContract.MIME);
    }
    @Test public void checksDocumentExtensions() {
        assertTrue(BackendContract.supportedFile("Game.XCI"));
        assertTrue(BackendContract.supportedFile("test.nro"));
        assertTrue(BackendContract.supportedFile("game.nsp"));
        assertFalse(BackendContract.supportedFile("game.nsp.apk"));
        assertFalse(BackendContract.supportedFile(null));
        assertFalse(BackendContract.supportedFile("keys.txt"));
    }
}
