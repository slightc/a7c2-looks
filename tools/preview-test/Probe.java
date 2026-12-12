package app.a7c2.looks;
import java.nio.file.*;
import java.io.*;
import java.util.Random;
public class Probe {
 public static void main(String[] args)throws Exception {
  byte[] p=Files.readAllBytes(Paths.get(args[0]));
  byte[] color=LookCodec.color(p);
  NativeLook base=new NativeLook(color,true),fit=new NativeLook(color,false);
  double[] out=new double[3],m=new double[9],q=new double[9];
  PreviewColor model=new PreviewColor(p);
  long t=System.nanoTime();
  LookLut lut=new LookLut(p,new LiveAdjustments(null));
  double bake=(System.nanoTime()-t)/1e6;
  t=System.nanoTime();
  LookLut still=new LookLut(model);
  double warmBake=(System.nanoTime()-t)/1e6;
  OldPreviewColor old=new OldPreviewColor(p);
  OldLookLut oldLut=new OldLookLut(p,new LiveAdjustments(null));
  try(DataOutputStream d=new DataOutputStream(new BufferedOutputStream(System.out))){
   int[] pixel=new int[1];
   Random inputs=new Random(20261210);
   for(int r=0;r<33;r++)for(int g=0;g<33;g++)for(int b=0;b<33;b++){
    base.invert(r/32.,g/32.,b/32.,out,m,q);
    for(double x:out)d.writeDouble(x);
    fit.render(out[0],out[1],out[2],out);
    for(double x:out)d.writeDouble(x);
    fit.render(r*32767/32.,g*32767/32.,b*32767/32.,out);
    for(double x:out)d.writeDouble(x);
    int R=inputs.nextInt(256),G=inputs.nextInt(256),B=inputs.nextInt(256);
    d.writeInt(R<<16|G<<8|B);
    int rgb=lut.apply(R,G,B);
    if(rgb!=still.apply(R,G,B))throw new AssertionError("neutral still/live mismatch");
    d.writeInt(rgb);
    pixel[0]=0xff000000|R<<16|G<<8|B;old.apply(pixel);d.writeInt(pixel[0]);
    d.writeInt(oldLut.apply(R,G,B));
   }
   // Cache key must include the complete baseline, not just its source hash.
   byte[] altered=color.clone();
   java.nio.ByteBuffer packet=java.nio.ByteBuffer.wrap(altered).order(java.nio.ByteOrder.LITTLE_ENDIAN);
   for(int i=0;i<128;i++){
       int offset=1779+292+4*i;
       packet.putInt(offset,packet.getInt(offset)*9/10);
   }
   PreviewColor changed=new PreviewColor(altered);
   int[] changedCube=new int[33*33*33];
   changed.bakeNative(changedCube,true);
   for(int r=0;r<33;r+=4)for(int g=0;g<33;g+=4)for(int b=0;b<33;b+=4){
       changed.sample(r/32.,g/32.,b/32.,out,m,q);
       int rgb=0xff000000 | ((int)Math.round(out[0]*255)<<16) | ((int)Math.round(out[1]*255)<<8) | (int)Math.round(out[2]*255);
       if(rgb!=changedCube[(r*33+g)*33+b])throw new AssertionError("stale inverse cache");
   }
   int[] alpha={0x12345678};
   model.apply(alpha);
   if((alpha[0]>>>24)!=0x12)throw new AssertionError("alpha changed");
   // /1 compatibility, including the legacy tone stage; random signed residuals.
   Random random=new Random(42);
   for(int tone=0;tone<=1;tone++){
    byte[] legacy=new byte[1324];
    for(int i=0;i<1215;i++)legacy[i]=(byte)(random.nextInt(128)-64);
    legacy[1215]=(byte)tone;legacy[1216]=60;legacy[1218]=-20;legacy[1219]=-1;
    int[] a=new int[65536];for(int i=0;i<a.length;i++)a[i]=random.nextInt();
    int[] b=a.clone();
    new OldPreviewColor(legacy).apply(a);new PreviewColor(legacy).apply(b);
    if(!java.util.Arrays.equals(a,b))throw new AssertionError("/1 regression");
    byte[] wrapped=new byte[16+legacy.length+846];
    System.arraycopy("A7ICLK02".getBytes(java.nio.charset.StandardCharsets.US_ASCII),0,wrapped,0,8);
    java.nio.ByteBuffer.wrap(wrapped).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(8,legacy.length).putInt(12,846);
    System.arraycopy(legacy,0,wrapped,16,legacy.length);
    int[] c={0x12345678,0x00ffffff,0x80000000},e=c.clone();
    new PreviewColor(legacy).apply(c);new PreviewColor(wrapped).apply(e);
    if(!java.util.Arrays.equals(c,e))throw new AssertionError("/1 icon wrapper regression");
   }
   double[] zero={.1,.8,.9};
   LatentGrid.applyFloat(new byte[1215],0,zero);
   if(!java.util.Arrays.equals(zero,new double[]{.1,.8,.9}))throw new AssertionError("zero residual");
   int[] samples=new int[65536];
   for(int i=0;i<samples.length;i++)samples[i]=random.nextInt();
   int checksum=0;
   for(int j=0;j<3;j++)for(int i=0;i<1000000;i++){
       int x=samples[i&65535];checksum^=lut.apply(x&255,x>>8&255,x>>16&255);
   }
   t=System.nanoTime();
   for(int i=0;i<3000000;i++){
       int x=samples[i&65535];checksum^=lut.apply(x&255,x>>8&255,x>>16&255);
   }
   System.err.printf("cold bake %.2f ms, warm bake %.2f ms, random RGB LUT %.2f MP/s, checksum %08x%n",
       bake,warmBake,3000000.0/(System.nanoTime()-t)*1000,checksum);
  }
 }
}
