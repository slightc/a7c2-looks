"""Compare unquantized Web vs Java, then compare 8-bit preview to the Web float LUT."""
import math, struct, sys

def lab(rgb):
    def linear(v):
        return v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4
    r,g,b=map(linear,rgb)
    xyz=((.4124564*r+.3575761*g+.1804375*b)/.95047,
         .2126729*r+.7151522*g+.0721750*b,
         (.0193339*r+.1191920*g+.9503041*b)/1.08883)
    f=lambda t: t**(1/3) if t>216/24389 else t*(841/108)+4/29
    x,y,z=map(f,xyz)
    return 116*y-16,500*(x-y),200*(y-z)

def de00(v,w):
    L,a,b=v; l,c,d=w
    C=math.hypot(a,b); D=math.hypot(c,d); avg=(C+D)/2
    G=.5*(1-math.sqrt(avg**7/(avg**7+25**7)))
    a*=1+G;c*=1+G
    C=math.hypot(a,b); D=math.hypot(c,d)
    h=math.degrees(math.atan2(b,a))%360; j=math.degrees(math.atan2(d,c))%360
    dh=j-h
    if C*D==0: dh=0
    elif dh>180: dh-=360
    elif dh< -180: dh+=360
    H=2*math.sqrt(C*D)*math.sin(math.radians(dh/2))
    hm=h+j if C*D==0 else (h+j)/2 if abs(h-j)<=180 else (h+j+360)/2 if h+j<360 else (h+j-360)/2
    lm=(L+l)/2; cm=(C+D)/2
    cos=lambda x:math.cos(math.radians(x))
    T=1-.17*cos(hm-30)+.24*cos(2*hm)+.32*cos(3*hm+6)-.20*cos(4*hm-63)
    SL=1+.015*(lm-50)**2/math.sqrt(20+(lm-50)**2);SC=1+.045*cm;SH=1+.015*cm*T
    RT=-2*math.sqrt(cm**7/(cm**7+25**7))*math.sin(math.radians(60*math.exp(-((hm-275)/25)**2)))
    x=(l-L)/SL;y=(D-C)/SC;z=H/SH
    return math.sqrt(max(0,x*x+y*y+z*z+RT*y*z))

assert abs(de00((50,2.6772,-79.7751),(50,0,-82.7485))-2.0425)<.0001
def rgb(n): return tuple(((n>>s)&255)/255 for s in (16,8,0))
def interp(nodes, pixel):
    xyz=[v*32 for v in rgb(pixel)]
    i,j,k=[min(31,int(v)) for v in xyz]
    r,g,b=[v-n for v,n in zip(xyz,(i,j,k))]
    out=[0.,0.,0.]
    for a in (0,1):
        for c in (0,1):
            for d in (0,1):
                weight=(r if a else 1-r)*(g if c else 1-g)*(b if d else 1-b)
                node=nodes[(i+a)*1089+(j+c)*33+k+d]
                for t in range(3):out[t]+=weight*node[t+3]
    return out

class Stats:
    def __init__(self):self.s=0;self.m=0;self.e=[]
    def add(self,a,b):
        e=[abs(x-y)*255 for x,y in zip(a,b)]
        self.s+=sum(x*x for x in e);self.m=max(self.m,*e);self.e.append(de00(lab(a),lab(b)))
    def report(self):
        n=len(self.e);e=sorted(self.e)
        return (math.sqrt(self.s/(3*n)),self.m,sum(e)/n,e[int(.95*(n-1))],e[-1])

ref=list(struct.iter_unpack('>9d',open(sys.argv[1],'rb').read()))
actual=list(struct.iter_unpack('>9dIIII',open(sys.argv[2],'rb').read()))
assert len(ref)==len(actual)==33**3
direct,native,new,old,oldlive=Stats(),Stats(),Stats(),Stats(),Stats()
inverse=0
for a,b in zip(ref,actual):
    inverse=max(inverse,*(abs(x-y) for x,y in zip(a[:3],b[:3])))
    direct.add(a[3:6],b[3:6])
    native.add(a[6:9],b[6:9])
    expected=interp(ref,b[9])
    new.add(expected,rgb(b[10]));old.add(expected,rgb(b[11]));oldlive.add(expected,rgb(b[12]))
print('inverse max:',inverse)
for name,s in [('ST direct',direct),('LM16 direct',native),('new LUT',new),('old direct',old),('old LUT',oldlive)]:
    print(name,'RMSE/max RGB, mean/p95/max DE00:',*(format(v,'.8g') for v in s.report()))
assert inverse<.01 and direct.report()[0]<.01 and direct.m<.2
assert native.report()[0]<.01 and native.m<.2
assert new.report()[0]<1.0 and new.report()[2]<.5
assert new.report()[0]<min(old.report()[0],oldlive.report()[0])
