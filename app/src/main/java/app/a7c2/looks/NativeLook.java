package app.a7c2.looks;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Neutral A7Look /2 color model, ported from sony-look-lab f9b0410.
 * Required Notice: Copyright (c) 2026 QAQLeonard, for original project-authored code.
 * PolyForm Noncommercial 1.0.0; see assets/notices, including R5ColorLab MIT.
 */
final class NativeLook {
    // A7F3LOOK + 1215-byte grid + A7C2ED03 header/length + SHA-256.
    private static final int AXIS = 8 + 1215 + 12 + 32;
    private static final int BASE = AXIS + 128 * 4, FIT = BASE + 804;
    private static final int[] ANGLES = new int[512];
    private static final int[] OFFSETS = {0,-512,-1024,512,-256,256,768,-768};
    private static final float[] YG = luminance();
    static {
        for (int i=0;i<512;i++) ANGLES[i]=(int)Math.round(Math.atan(i/512.0)*512/Math.PI);
    }
    static byte[] baselineKey(byte[] packet) {
        return java.util.Arrays.copyOfRange(packet, AXIS, FIT);
    }

    final float[] m = new float[9216], n = new float[9216];
    final double[] threshold = new double[3], k = new double[4], gain = new double[4];
    final float[] gamma = new float[32768], inverseGamma;
    final boolean enabled, scale;
    final double cutoff;
    private final byte[] packet;

    NativeLook(byte[] packet, boolean baseline) {
        this.packet=packet;
        ByteBuffer b=ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        int start=baseline?BASE:FIT;
        int[] d=new int[69], node=new int[16];
        for(int i=0;i<69;i++) d[i]=b.getInt(start+4*i);
        enabled=d[0]<0; scale=(d[0]>>>23&1)!=0;
        node[0]=d[0]>>>11&1023; node[1]=d[0]&1023;
        for(int i=1;i<5;i++){node[3*i-1]=d[i]>>>22;node[3*i]=d[i]>>>11&1023;node[3*i+1]=d[i]&1023;}
        node[14]=d[5]>>>22;node[15]=d[5]>>>11&1023;
        float[][] a=new float[6][16];
        for(int j=0;j<6;j++)for(int i=0;i<8;i++){
            a[j][2*i]=decode(d[6+8*j+i],true);a[j][2*i+1]=decode(d[6+8*j+i],false);
        }
        float[] u=new float[16],w=new float[16];
        for(int i=0;i<8;i++){u[2*i]=d[54+i]>>>18&4095;u[2*i+1]=d[54+i]>>>2&4095;}
        w[0]=(d[63]>>>8&255)/128f;w[1]=(d[63]&255)/128f;
        for(int j=0;j<3;j++)for(int i=0;i<4;i++)w[2+4*j+3-i]=(d[64+j]>>>(8*i)&255)/128f;
        w[14]=(d[67]>>>24)/128f;w[15]=(d[67]>>>16&255)/128f;
        threshold[0]=(d[67]&65535)/32.0;threshold[1]=(d[68]>>>16)/32.0;threshold[2]=(d[68]&65535)/32.0;
        float c0=decode(d[62],true),c1=decode(d[62],false);
        int cl=d[0]>>>26&3;
        float factor=cl<=2?1f/(8192<<cl):1f/65536;
        for(int h=0;h<1024;h++){
            int i=-1,j=0,x0=0,x1=0;
            for(int t=0;t<15;t++)if(node[t]<node[t+1]&&h>=node[t]&&h<node[t+1]){i=t;j=t+1;x0=h-node[t];x1=node[j]-h;}
            if(i<0&&h<node[0]){i=15;j=0;x0=h-node[15]+1024;x1=node[0]-h;}
            if(i<0&&node[15]<=1022&&h>=node[15]){i=15;j=0;x0=h-node[15];x1=node[0]-h+1024;}
            if(i<0)continue;
            for(int row=0;row<3;row++){
                float ai=a[2*row][i],aj=a[2*row][j],bi=a[2*row+1][i],bj=a[2*row+1][j];
                float p=(ai*x1+aj*x0)*u[i]*factor,q=(bi*x1+bj*x0)*u[i]*factor;
                float aiw=ai*w[i],ajw=aj*w[j],biw=bi*w[i],bjw=bj*w[j];
                float pp=(aiw*x1+ajw*x0)*u[i]*factor,qq=(biw*x1+bjw*x0)*u[i]*factor;
                float diag=(-x1*(aiw+biw)-(ajw+bjw)*x0)*u[i]*factor;
                int z=9*h+3*row, ca=(row+1)%3, cb=(row+2)%3;
                // The third row's off-diagonal order is R,G; the second is R,B.
                if(row==1){ca=0;cb=2;}
                m[z+ca]=-p;m[z+cb]=-q;
                m[z+row]=row==2?(p+c0)+q:(q+p)+(row==1?c1:c0);
                n[z+ca]=pp;n[z+cb]=qq;n[z+row]=diag;
            }
        }
        int[] x=new int[128],y=new int[128];
        for(int i=0;i<128;i++){x[i]=b.getInt(AXIS+4*i);y[i]=b.getInt(start+292+4*i);}
        int l=0,h=0;
        for(int i=1;i<gamma.length;i++){
            int t=i*128;
            if(t>x[h]){l=h;while(h<127&&t>=x[h])h++;if(t>=x[127])l=127;}
            float wgt=h==l?0:(float)((double)(x[h]-t)/(x[h]-x[l]));
            gamma[i]=Math.min(16368,((int)(y[l]*wgt+y[h]*(1-wgt)))>>4);
        }
        for(int i=0;i<4;i++){
            int v=b.getShort(start+276+2*i)>>2&511;
            k[i]=(v>=256?v-512:v)/256.0;
            gain[i]=(b.getShort(start+284+2*i)>>3&255)/64.0;
        }
        cutoff=YG[(int)gamma[below(gamma,below(YG,15360))]];
        inverseGamma=baseline?inverse(gamma,16384):null;
    }
    private static float decode(int d,boolean hi){
        int v=hi?d>>>18:d>>>2&16383;
        boolean neg=(d&(hi?0x80000000:0x8000))!=0;
        return (neg? -((v&~1)^16383):v)/1024f;
    }
    private static int below(float[] t,double v){int i=0;while(i+1<t.length&&t[i+1]<v)i++;return i;}
    private static float[] luminance(){
        int[] b=new int[512],o=new int[512],t=new int[2049];
        for(int i=0;i<512;i++){int v=4*i;b[i]=v<=512?v:(int)((v-512)*.90625f)+512;}
        int ed=511;while(ed>0&&b[ed]==b[ed-1])ed--;
        int[] edges={0,ed/8,ed/4,3*ed/4,ed};
        for(int s=0;s<4;s++){
            int lo=edges[s],hi=edges[s+1],span=hi-lo;
            for(int i=lo;i<hi;i++){
                float pos=(float)(i-lo)*span*(1f/span);
                int ip=(int)Math.floor(pos);
                o[i]=(int)((b[lo+ip+1]-b[lo+ip])*(pos-ip)+b[lo+ip]);
            }
        }
        for(int i=ed;i<512;i++)o[i]=b[511];
        for(int i=0;i<511;i++){
            int c=o[i],d=o[i+1],mid=(c+d+1)>>>1;
            t[4*i]=c;t[4*i+1]=(mid+c+1)>>>1;t[4*i+2]=mid;t[4*i+3]=mid;
        }
        for(int i=2044;i<2049;i++)t[i]=t[2043];
        float[] out=new float[32768];
        for(int i=0;i<2048;i++)for(int j=0;j<16;j++)out[16*i+j]=16*t[i]+j*(t[i+1]-t[i]);
        return out;
    }
    private static float[] inverse(float[] t,int count){
        float[] out=new float[16384], monotone=new float[count];
        float max=-Float.MAX_VALUE;
        for(int i=0;i<count;i++){max=Math.max(max,t[i]);monotone[i]=max;}
        int x=0;
        for(int y=0;y<out.length;y++){
            while(x<count-1&&monotone[x+1]<y)x++;
            double a=monotone[x],b=monotone[Math.min(x+1,count-1)];
            out[y]=(float)(x+(b>a?clip((y-a)/(b-a),1):0));
        }
        return out;
    }
    private static final float[] INVERSE_Y=inverse(YG,YG.length);
    private static double clip(double x,double hi){return Math.max(0,Math.min(hi,x));}
    private static double lerp(float[] a,double x){x=clip(x,a.length-1.001);int i=(int)x;return a[i]+(a[i+1]-a[i])*(x-i);}
    private static double area(double cr,double cb){
        double x=cr-72,y=cb+54;
        return Math.max(0,Math.min(Math.min(.25*cr+.109375*cb,-.53125*cr-.828125*cb),Math.min(-.765625*x+.359375*y,-.328125*x+.9375*y)));
    }
    private double hue(double r,double g,double b,boolean discrete){
        double y=(109*r+366*g+37*b)/512;
        if(discrete)y=(float)y;
        double u=(r-y)*(scale?.875:1),v=(b-y)*(scale?.5:1);
        if(discrete){u=(float)u;v=(float)v;}
        double a=Math.abs(u),c=Math.abs(v),hi=Math.max(a,c),lo=Math.min(a,c);
        double angle=discrete?ANGLES[hi==0?0:(int)Math.min(511,Math.round(512*lo/hi))]:hi==0?0:Math.atan(lo/hi)*512/Math.PI;
        return Math.min(discrete?1023:1023.999,Math.abs(OFFSETS[(a>c?4:0)+(u<0?2:0)+(v<0?1:0)]+angle));
    }
    // Native forward path mirrors Web float32 boundaries and integer truncation.
    void render(double r,double g,double b,double[] out){
        if(enabled){
            int h=9*(int)hue(r,g,b,true);
            float rr=(float)(r*r),gg=(float)(g*g),bb=(float)(b*b);
            for(int i=0;i<3;i++){
                int j=h+3*i;
                float lin=(float)((float)((float)(m[j]*r)+m[j+1]*g)+m[j+2]*b);
                float quad=(float)((float)((float)(n[j]*rr)+(double)n[j+1]*gg)+(double)n[j+2]*bb)/16384;
                out[i]=(int)clip((float)(lin+Math.max(0,quad-threshold[i])),16383);
            }
            r=out[0];g=out[1];b=out[2];
        }
        r=gamma[(int)clip(r,32767)];g=gamma[(int)clip(g,32767)];b=gamma[(int)clip(b,32767)];
        double dr=r-g,db=b-g,cr=dr+k[db<0?2:0]*db,cb=db+k[dr<0?3:1]*dr;
        cr=Math.max(-8192,Math.min(8191,cr*.5*gain[cr<0?3:1]));
        cb=Math.max(-8192,Math.min(8191,cb*.5*gain[cb<0?2:0]));
        int y=(int)((19*r+38*g+7*b)/64);
        cr=Math.floor((float)(32768+cr))-32768;cb=Math.floor((float)(32768+cb))-32768;
        double a=area(cr,cb),s=clip(255-((int)Math.max(0,y-cutoff)>>3),255)/256;
        cr=(int)((Math.rint((float)(32768+cr+a*.234375))-32768)*s);
        cb=(int)((Math.rint((float)(32768+cb+a*.28125))-32768)*s);
        int luma=(int)clip(YG[y]*(17280/16384.0),16383);
        out[0]=clip((int)((luma*10000+14020*cr)/10000)/16383.0,1);
        out[1]=clip((int)((luma*10000-7141*cr-3441*cb)/10000)/16383.0,1);
        out[2]=clip((int)((luma*10000+17720*cb)/10000)/16383.0,1);
        LatentGrid.applyFloat(packet,8,out);
    }
    // Approximate ST inversion: continuous hue interpolation and four iterations.
    void invert(double r,double g,double b,double[] out,double[] mat,double[] quad){
        r*=16383;g*=16383;b*=16383;
        double yo=.299*r+.587*g+.114*b,cr=(r-yo)/1.402,cb=(b-yo)/1.772;
        double y=lerp(INVERSE_Y,yo/(17280/16384.0));
        double s=Math.max(1,255-((int)Math.max(0,y-cutoff)>>3))/256.0;
        double u=cr/s,v=cb/s,a=0;
        for(int i=0;i<5;i++)a=area(u-a*.234375,v-a*.28125);
        cr=u-a*.234375;cb=v-a*.28125;
        double up=cr/(.5*Math.max(1.0/64,gain[cr>=0?1:3])),vp=cb/(.5*Math.max(1.0/64,gain[cb>=0?0:2]));
        double d1=0,d2=0;
        for(int i=3;i>=0;i--){
            boolean n1=(i&2)!=0,n2=(i&1)!=0;
            double ku=k[n2?2:0],kv=k[n1?3:1],det=1-ku*kv;
            if(Math.abs(det)<1e-12)continue;
            double aa=(up-ku*vp)/det,bb=(vp-kv*up)/det;
            if(i==3||((aa<0)==n1&&(bb<0)==n2)){d1=aa;d2=bb;}
        }
        double green=y-19/64.0*d1-7/64.0*d2;
        r=lerp(inverseGamma,green+d1);g=lerp(inverseGamma,green);b=lerp(inverseGamma,green+d2);
        if(enabled){
            double yr=r,yg=g,yb=b;
            for(int it=0;it<4;it++){
                double h=hue(r,g,b,false);int i=(int)h,j=(i+1)&1023;double f=h-i;
                for(int z=0;z<9;z++){mat[z]=m[9*i+z]+((double)m[9*j+z]-m[9*i+z])*f;quad[z]=n[9*i+z]+((double)n[9*j+z]-n[9*i+z])*f;}
                double vr=yr-Math.max((quad[0]*r*r+quad[1]*g*g+quad[2]*b*b)/16384-threshold[0],0);
                double vg=yg-Math.max((quad[3]*r*r+quad[4]*g*g+quad[5]*b*b)/16384-threshold[1],0);
                double vb=yb-Math.max((quad[6]*r*r+quad[7]*g*g+quad[8]*b*b)/16384-threshold[2],0);
                double A=mat[4]*mat[8]-mat[5]*mat[7],B=mat[5]*mat[6]-mat[3]*mat[8],C=mat[3]*mat[7]-mat[4]*mat[6];
                double det=mat[0]*A+mat[1]*B+mat[2]*C;
                if(!(Math.abs(det)>1e-9))break;
                r=clip((A*vr+(mat[2]*mat[7]-mat[1]*mat[8])*vg+(mat[1]*mat[5]-mat[2]*mat[4])*vb)/det,32767);
                g=clip((B*vr+(mat[0]*mat[8]-mat[2]*mat[6])*vg+(mat[2]*mat[3]-mat[0]*mat[5])*vb)/det,32767);
                b=clip((C*vr+(mat[1]*mat[6]-mat[0]*mat[7])*vg+(mat[0]*mat[4]-mat[1]*mat[3])*vb)/det,32767);
            }
        }
        out[0]=r;out[1]=g;out[2]=b;
    }
}
