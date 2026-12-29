package io.github.nikkittap.timelineexporter.film

/**
 * The film's shaders, GLSL ES 3.00.
 *
 * The globe is found per pixel and the map under it is a set of masks: land,
 * borders, towns, roads. So a style is one short program, and all styles
 * share the same map.
 */
internal object Looks {

    /** The whole picture as one strip of two triangles. */
    val SCREEN = """
        #version 300 es
        precision highp float;
        out vec2 uv;
        void main(){uv=vec2(gl_VertexID&1,gl_VertexID>>1);gl_Position=vec4(uv*2.-1.,0.,1.);}
    """.trimIndent()

    /** What every style starts with: where on the map a pixel is. */
    val HEAD = """
        #version 300 es
        precision highp float;
        uniform vec3 eye,right,up,fwd;uniform vec4 lens;uniform float c,unit,time,near;uniform vec4 base;
        uniform vec3 winB,winM;uniform sampler2D A,M,B;uniform vec3 sun;uniform vec2 screen;
        in vec2 uv;out vec4 result;
        const float PI=3.14159265;
        float hash(vec2 p){p=fract(p*vec2(.1031,.1130));p+=dot(p,p.yx+33.33);return fract((p.x+p.y)*p.x*37.);}
        float noise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);
            return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),f.x),f.y);}
        vec3 dir,p,n;vec2 d,dax,day;float cover,mu,air,lat,lon;
        void find(){
            vec2 q=uv*2.-1.;dir=normalize(fwd+right*(q.x-lens.w)*lens.x+up*(q.y-lens.z)*lens.y);
            vec3 e=eye+vec3(0,0,1);float b=dot(e,dir),disc=b*b-c;
            cover=clamp(disc/max(fwidth(disc),1e-9)+.5,0.,1.);if(b>0.)cover=0.;
            air=max(0.,sqrt(max(0.,dot(e,e)-b*b))-1.);
            float t=c/(-b+sqrt(max(disc,0.)));p=eye+dir*t;n=normalize(p+vec3(0,0,1));mu=clamp(dot(n,-dir),0.,1.);
            float ab=base.x*p.z+base.y*p.y,sa=clamp(base.x+ab,-.9945,.9945);
            float w=atan(p.x,base.y*(1.+p.z)-base.x*p.y);
            float f=clamp((sa-base.x)/(1.-sa*base.x),-.99999,.99999);
            d=vec2(w,-.5*log((1.+f)/(1.-f)))/(2.*PI);lat=asin(clamp(base.x+ab,-1.,1.));lon=w;
            dax=dFdx(d);day=dFdy(d);if(abs(dax.x)>.3)dax.x=0.;if(abs(day.x)>.3)day.x=0.;
        }
        vec4 pick(sampler2D s,vec3 win,vec2 o){vec2 q=(o-win.xy)/win.z*vec2(1,-1);return textureGrad(s,q+.5,dax/win.z*vec2(1,-1),day/win.z*vec2(1,-1));}
        float inside(vec3 win,vec2 o){if(win.z<=0.)return 0.;vec2 q=abs(o-win.xy)/win.z;return smoothstep(.495,.44,max(q.x,q.y));}
        vec4 mask(vec2 o){
            if(lat>1.476)return vec4(0);
            float b=inside(winB,o),m=inside(winM,o);vec4 r=vec4(0);
            if(b<1.){vec2 q=vec2(base.z+o.x,1.-base.w-o.y);r=textureGrad(A,vec2(fract(q.x),q.y),dax*vec2(1,-1),day*vec2(1,-1));
                if(m>0.)r=mix(r,pick(M,winM,o),m);}
            if(b>0.)r=mix(r,pick(B,winB,o),b);
            return r;
        }
        // Land around a point, softened over a distance given in map units.
        float soft(vec2 o,float r){
            float s=0.;
            for(int i=0;i<9;i++){
                float a=float(i)*2.4,k=i==0?0.:r*(i<5?.55:1.1);vec2 q=o+vec2(cos(a),sin(a))*k;
                float b=inside(winB,q);vec2 g=vec2(base.z+q.x,1.-base.w-q.y);
                float v=b>.5?textureLod(B,(q-winB.xy)/winB.z*vec2(1,-1)+.5,max(0.,log2(r*.8/winB.z*2560.))).r
                    :textureLod(A,vec2(fract(g.x),g.y),max(0.,log2(r*.8*4096.))).r;
                s+=v*(i==0?2.:1.);
            }
            return s/10.;
        }
    """.trimIndent() + "\n"

    /** Dusk seen from orbit; towns shine by their real populations. */
    val NIGHT = HEAD + """
        void main(){
            find();vec2 px=uv*screen;
            float low=dot(normalize(eye+vec3(0,0,1)+dir*max(.2,length(eye))),sun);
            // Air
            float scale=mix(.030,.011,near),toSun=smoothstep(-.55,.75,dot(normalize(dir-fwd*.6),sun)+.25*near);
            vec3 dawn=mix(vec3(.22,.36,.86),vec3(1.,.47,.42),toSun);
            vec3 sky=mix(vec3(.022,.030,.105),vec3(.075,.070,.21),near*.8);
            float star=hash(floor(px/3.));sky+=step(.9985,star)*vec3(.7,.8,1.)*(.25+.75*hash(px.yx/7.))*.7*(1.-near*.35);
            float glow=exp(-air/scale);
            sky+=dawn*glow*mix(.75,.95,near)+vec3(1.,.72,.50)*exp(-air/(scale*.23))*toSun*.75;
            sky+=mix(vec3(.10,.10,.36),vec3(.62,.20,.42),toSun)*exp(-air/(scale*4.5))*.42;
            vec3 col=vec3(0);
            if(cover>0.){
                vec4 m=mask(d);float light=dot(n,sun),dayside=smoothstep(-.10,.42,light),dk=(light-.02)/.13,dusk=exp(-dk*dk);
                float r=winB.z>0.?winB.z*.012:.004,s=soft(d,r);
                vec3 sea=mix(vec3(.022,.045,.165),vec3(.13,.34,.66),dayside);
                vec3 land=mix(vec3(.070,.092,.255),vec3(.62,.47,.52),dayside);
                sea+=vec3(.02,.075,.16)*s*(1.-dayside*.4);             // shallow water
                land*=.86+.22*s+.16*(noise(d*screen.x/max(winB.z,.12)*.045)-.5);
                vec3 g=mix(sea,land,m.r);
                g+=vec3(.50,.17,.26)*dusk*(.55+.25*m.r)*(1.-near*.35);
                g+=vec3(.20,.24,.52)*m.g*.42*(1.-dayside);
                float dark=1.-dayside;
                g+=vec3(1.,.60,.24)*(m.b*.30+m.a*.20)*dark;
                // Water shines towards the dawn.
                vec3 h=normalize(sun-dir);g+=vec3(1.,.50,.42)*pow(max(0.,dot(n,h)),42.)*(1.-m.r)*.55;
                float haze=pow(1.-mu,mix(2.6,6.5,near));
                g=mix(g,dawn*.92+vec3(.05,.03,.12),clamp(haze*1.02,0.,1.));
                col=g;
            }
            col=mix(sky,col,cover);
            col+=(hash(px+fract(time)*61.)-.5)/130.;
            result=vec4(col,1.);
        }
    """.trimIndent()

    /** Five flat inks; every trip has a palette of its own. */
    val POSTER = HEAD + """
        uniform vec3 pal[10];uniform vec3 wipe;uniform float layer;
        void main(){
            find();vec2 px=uv*screen;float r=length(px-wipe.xy)-wipe.z;int k=r<0.?5:0;
            vec3 sky=pal[k],sea=pal[k+1],shoal=pal[k+2],land=pal[k+3],ink=pal[k+4];
            float ring=clamp(9.*unit-abs(r)+.5,0.,1.)*step(.5,wipe.z);
            if(layer<.5){result=vec4(mix(sky,ink,ring),1.);return;}
            if(cover<=0.){result=vec4(0);return;}
            vec4 m=mask(d);
            // The land lies on the water like cut paper: its shadow falls down and to the right.
            vec2 fall=dax*(-11.*unit)+day*(11.*unit);
            float lim=winB.z>0.?winB.z*.03:.02;fall=clamp(fall,-lim,lim);
            float shade=mask(d+fall).r;
            float s=soft(d,winB.z>0.?winB.z*.022:.007);
            float edge=fwidth(s)+1e-5;
            vec3 g=mix(sea,shoal,clamp((s-.17)/edge+.5,0.,1.)*.55);
            g=mix(g,shoal,clamp((s-.36)/edge+.5,0.,1.)*.75);
            g=mix(g,mix(sea,ink,.62),clamp(shade*2.-.5,0.,1.)*.85);
            float a=clamp((m.r-.5)/max(fwidth(m.r),.02)+.5,0.,1.);
            vec3 l=mix(land,ink,m.g*.42);
            g=mix(g,l,a);
            // Screen print: the shade of the globe is made of dots.
            float lam=dot(n,sun),tone=(1.-smoothstep(-.05,.72,lam))*(1.-near);
            vec2 q=mat2(.866,.5,-.5,.866)*px/(15.*unit);q=fract(q)-.5;
            float dotr=sqrt(tone)*.74,da=clamp((dotr-length(q))*15.*unit+.5,0.,1.)*step(.01,tone);
            g=mix(g,ink,da*.88);
            g=mix(g,ink,ring);
            g*=1.+(hash(floor(px/2.))-.5)*.035;
            result=vec4(g*cover,cover);
        }
    """.trimIndent()

    /** Everything is engraved with fine lines; two inks melt into each other. */
    val PASS = HEAD + """
        uniform float page;
        float rule(float v,float dens,float half_){float s=fwidth(v);return clamp(half_-abs(fract(v*dens+.5)-.5)/(dens*s)+.5,0.,1.);}
        float even(float v,float gap,float half_){   // lines at the same distance on the screen at any height
            float fw=max(fwidth(v),1e-9),lv=log2(fw*gap*unit),fl=floor(lv),f=lv-fl,s=exp2(fl);
            float t=v/s,i=floor(t+.5),dist=abs(t-i)*s/fw,odd=mod(i,2.);
            return clamp((half_*unit-dist)*1.+.5,0.,1.)*mix(1.,1.-smoothstep(.1,.9,f),odd);
        }
        void main(){
            find();vec2 px=uv*screen,x=px/unit;
            bool cloth=uv.x<page;
            float mixer=smoothstep(.0,1.,uv.y*.75+uv.x*.35-.05);
            vec3 ink=mix(vec3(.02,.36,.46),vec3(.42,.16,.50),mixer);
            vec3 paper=mix(mix(vec3(.80,.925,.90),vec3(.90,.90,.965),smoothstep(0.,.55,uv.y)),vec3(.975,.865,.885),smoothstep(.45,1.,uv.y+.12*uv.x));
            paper*=.985+.03*noise(x/2.3);
            vec3 col=paper;float gold=0.;
            // Guilloche behind the globe
            float a=x.x/1080.*6.2832,w1=0.;
            for(int i=0;i<3;i++){float f=float(i);float y=x.y+34.*sin(a*(1.+f)+f*1.7)+22.*sin(a*(3.-f)-f);w1=max(w1,clamp(1.05*unit-abs(mod(y+f*11.,33.)-16.5)*unit+.5,0.,1.)*.75);}
            col=mix(col,ink,w1*.24);gold=w1*.16;
            if(cover>0.){
                vec4 m=mask(d);float lam=dot(n,sun),shade=1.-smoothstep(-.1,.95,lam);
                float grazing=smoothstep(.05,.30,mu);
                float s=soft(d,winB.z>0.?winB.z*.016:.006);
                vec3 g=mix(paper*vec3(.93,.975,.985),paper*1.035,m.r);float k=0.;
                float sea=even(lat,10.5,mix(.55,2.3,shade)+s*1.5)*mix(.35,1.,grazing);
                k=sea*(1.-m.r)*.62;
                float fs=fwidth(s)+1e-6;
                for(int i=0;i<3;i++){float v=.10+.12*float(i);k=max(k,clamp(1.1*unit-abs(s-v)/fs+.5,0.,1.)*(1.-m.r)*(.45+.2*float(i))*grazing);}
                float hatch=even(lat*.62+lon*.8,13.,mix(.25,1.7,shade));
                k=max(k,hatch*m.r*.34*grazing);
                k=max(k,clamp(1.5*unit-abs(m.r-.5)/max(fwidth(m.r),.004)+.5,0.,1.)*.95);
                k=max(k,m.g*m.r*.55);
                float limb=clamp(1.-mu/max(fwidth(mu),1e-5)/(3.*unit),0.,1.);k=max(k,limb);
                col=mix(col,mix(g,ink,k),cover);gold=mix(gold,k*.92+.05*m.r,cover);
            }
            if(cloth){
                vec3 c=vec3(.055,.105,.255)*(.90+.10*noise(x*vec2(.9,.22))+.10*noise(x*vec2(.22,.9)));
                vec3 au=mix(vec3(.72,.53,.27),vec3(1.,.88,.60),smoothstep(-.25,.25,sin((uv.x+uv.y*.6)*5.-time*1.1)));
                col=mix(c,au,gold);
                if(page<1.)col*=1.-.55*exp(-(page-uv.x)*9.);
            }else if(page>0.)col*=1.-.42*exp(-(uv.x-page)*7.)*smoothstep(0.,.15,page);
            result=vec4(col,1.);
        }
    """.trimIndent()

    /** Ways over the globe. Their points are relative to the point the camera looks at. */
    val WAY = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec3 a;layout(location=1) in vec3 b;layout(location=2) in vec2 s;
        uniform vec3 eye,right,up,fwd;uniform vec4 lens;uniform vec2 screen,nudge;uniform float width;
        out vec2 local;out float len;out float at;out vec3 where;
        vec4 view(vec3 q){vec3 v=q-eye;float z=dot(v,fwd);return vec4(dot(v,right)/lens.x+lens.w*z,dot(v,up)/lens.y+lens.z*z,0.,z);}
        void main(){
            vec4 p=view(a),q=view(b);
            if(p.w<1e-5||q.w<1e-5){gl_Position=vec4(3.,3.,3.,1.);return;}
            vec2 h=screen*.5,x=p.xy/p.w*h,y=q.xy/q.w*h;len=max(distance(x,y),1e-4);
            float w=width*.5,r=w+1.;vec2 dir=len<.01?vec2(1,0):(y-x)/len,side=vec2(-dir.y,dir.x);
            float along=(gl_VertexID&1)==0?-r:len+r,across=(gl_VertexID&2)==0?-r:r;local=vec2(along,across);
            float f=clamp(along/len,0.,1.);at=mix(s.x,s.y,f);where=mix(a,b,f);
            gl_Position=vec4((x+dir*along+side*across+nudge)/h,0.,1.);
        }
    """.trimIndent()

    val THREAD = """
        #version 300 es
        precision highp float;
        in vec2 local;in float len;in float at;in vec3 where;
        uniform vec3 eye;uniform float c,width,soft_,dash;uniform vec4 color,fresh;uniform vec4 span; // from, to, fade at the start, length of the fresh part
        out vec4 result;
        void main(){
            if(at<span.x||at>span.y)discard;
            vec3 v=where-eye;float l=length(v);v/=l;float b=dot(eye+vec3(0,0,1),v),disc=b*b-c;
            if(disc>0.&&b<0.&&c/(-b+sqrt(disc))<l*.996)discard;
            float d=length(vec2(local.x-clamp(local.x,0.,len),local.y)),w=width*.5;
            float a=soft_>.5?pow(clamp(1.-d/w,0.,1.),2.2):clamp(w-d+.5,0.,1.);
            if(dash>0.&&fract(at*dash)>.56)discard;
            if(span.z>0.)a*=smoothstep(span.x,span.x+span.z,at);
            vec4 k=mix(color,fresh,span.w>0.?smoothstep(span.y-span.w,span.y,at):0.);
            result=soft_>.5?vec4(k.rgb*k.a*a,0.):vec4(k.rgb,k.a*a);
        }
    """.trimIndent()

    /** Lights of the towns. */
    val LIGHTS = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec4 town;
        uniform mat3 turn;uniform vec3 target,eye,right,up,fwd,sun;uniform vec4 lens;uniform vec2 screen;uniform float scale,power;out vec4 tint;
        void main(){
            vec3 q=turn*(town.xyz-target),v=q-eye,n=q+vec3(0,0,1);float z=dot(v,fwd);
            float facing=dot(n,normalize(-v));
            if(z<1e-5||facing<.02){gl_Position=vec4(3.,3.,3.,1.);gl_PointSize=1.;return;}
            float e=town.w*scale/z,r=clamp(sqrt(e)*1.15,1.6,13.);
            float dark=1.-smoothstep(-.12,.20,dot(n,sun));
            tint=vec4(mix(vec3(1.,.55,.20),vec3(1.,.83,.58),clamp(town.w*.5,0.,1.)),min(1.,e*power/(r*r))*dark*smoothstep(.02,.3,facing));
            gl_PointSize=r*2.;gl_Position=vec4(dot(v,right)/(lens.x*z)+lens.w,dot(v,up)/(lens.y*z)+lens.z,0.,1.);
        }
    """.trimIndent()

    val LIGHT = """
        #version 300 es
        precision highp float;
        in vec4 tint;out vec4 result;
        void main(){float d=length(gl_PointCoord*2.-1.),a=clamp(1.-d,0.,1.);result=vec4(tint.rgb*tint.a*a*a*(1.+a),0.);}
    """.trimIndent()

    /** The flat map: map units to clip units by [place], the origin at [home]. */
    val FILL = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec2 pos;
        uniform vec4 place;uniform vec2 home;
        void main(){gl_Position=vec4(home+vec2(dot(pos,place.xy),dot(pos,place.zw)),0.,1.);}
    """.trimIndent()

    val FLAT = """
        #version 300 es
        precision mediump float;
        uniform vec4 color;out vec4 result;
        void main(){result=color;}
    """.trimIndent()

    /** Every segment is an instance: a capsule of constant width on the screen. */
    val LINE = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec4 ends;
        uniform vec4 place;uniform vec2 home;uniform vec2 screen;
        uniform float width;uniform vec4 color;
        out vec2 local;out vec2 size;out vec4 tint;
        void main(){
            vec2 a=(home+vec2(dot(ends.xy,place.xy),dot(ends.xy,place.zw)))*screen;
            vec2 b=(home+vec2(dot(ends.zw,place.xy),dot(ends.zw,place.zw)))*screen;
            float w=width*.5,len=max(distance(a,b),.0001),reach=w+1.;
            vec2 dir=(b-a)/len,side=vec2(-dir.y,dir.x);
            float along=(gl_VertexID&1)==0?-reach:len+reach,across=(gl_VertexID&2)==0?-reach:reach;
            local=vec2(along,across);size=vec2(len,w);
            tint=color;
            gl_Position=vec4((a+dir*along+side*across)/screen,0.,1.);
        }
    """.trimIndent()

    val CAPSULE = """
        #version 300 es
        precision highp float;
        in vec2 local;in vec2 size;in vec4 tint;
        out vec4 result;
        void main(){
            float d=length(vec2(local.x-clamp(local.x,0.,size.x),local.y));
            float a=clamp(size.y-d+.5,0.,1.)*tint.a;
            if(a<.002)discard;
            result=vec4(tint.rgb,a);
        }
    """.trimIndent()

    /** A word or a picture around its centre, in pixels. */
    val WORD = """
        #version 300 es
        precision highp float;
        uniform vec4 place;uniform vec4 turn;uniform vec2 screen;out vec2 uv;
        void main(){
            uv=vec2(gl_VertexID&1,gl_VertexID>>1);vec2 q=(uv-.5)*place.zw;
            vec2 p=place.xy+vec2(q.x*turn.x-q.y*turn.y,q.x*turn.y+q.y*turn.x);
            gl_Position=vec4(p.x/screen.x*2.-1.,1.-p.y/screen.y*2.,0.,1.);
        }
    """.trimIndent()

    val INK = """
        #version 300 es
        precision highp float;
        uniform sampler2D image;uniform vec4 tint;in vec2 uv;out vec4 result;
        void main(){
            result=vec4(tint.rgb,1.)*texture(image,uv).r*tint.a;
        }
    """.trimIndent()
}
