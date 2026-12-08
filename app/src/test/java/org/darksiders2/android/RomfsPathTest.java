package org.darksiders2.android;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
public class RomfsPathTest {
    @Test public void valid()throws Exception{assertEquals("/folder/тест",RomfsAccess.decode("/folder/тест".getBytes(StandardCharsets.UTF_8)));}
    @Test(expected=IOException.class) public void traversal()throws Exception{RomfsAccess.decode("/../a".getBytes(StandardCharsets.UTF_8));}
    @Test(expected=IOException.class) public void invalidUtf8()throws Exception{RomfsAccess.decode(new byte[]{47,(byte)255});}
    @Test(expected=IOException.class) public void emptyComponent()throws Exception{RomfsAccess.decode("/a//b".getBytes(StandardCharsets.UTF_8));}
}
