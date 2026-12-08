package org.darksiders2.android;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Original synthetic bytes, not a game executable. */
final class NsoFixture {
    static byte[] create() {
        byte[] file=new byte[277];
        ByteBuffer b=ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        file[0]='N';file[1]='S';file[2]='O';file[3]='0';
        b.putInt(12,1|8|16|32);
        b.putInt(16,256);b.putInt(20,0);b.putInt(24,16);
        b.putInt(32,273);b.putInt(36,4096);b.putInt(40,2);
        b.putInt(48,275);b.putInt(52,8192);b.putInt(56,2);b.putInt(60,32);
        // 16 literals require a one-byte length extension, hence 18 stored bytes.
        // Adjust following offsets for the extension.
        file=java.util.Arrays.copyOf(file,278);
        b=ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(32,274);b.putInt(48,276);
        b.putInt(96,18);b.putInt(100,2);b.putInt(104,2);
        file[256]=(byte)0xf0;file[257]=1;
        for(int i=0;i<16;i++)file[258+i]=(byte)(i+1);
        file[274]=42;file[275]=43;file[276]=7;file[277]=8;
        try{
            MessageDigest sha=MessageDigest.getInstance("SHA-256");
            int[] offsets={258,274,276},sizes={16,2,2};
            for(int i=0;i<3;i++){
                sha.update(file,offsets[i],sizes[i]);
                System.arraycopy(sha.digest(),0,file,160+i*32,32);
            }
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        return file;
    }
}
