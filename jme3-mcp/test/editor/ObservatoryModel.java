package qa;

import com.jme3.anim.*;
import com.jme3.asset.AssetManager;
import com.jme3.export.binary.BinaryExporter;
import com.jme3.light.*;
import com.jme3.material.*;
import com.jme3.math.*;
import com.jme3.scene.*;
import com.jme3.scene.shape.*;
import com.jme3.terrain.geomipmap.*;
import com.jme3.util.SkyFactory;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.sound.sampled.*;

/** Source assets for the Cumbre Nueve radio observatory. All distances are metres. */
final class ObservatoryModel {
    final AssetManager assets;
    final Path dir;
    final Map<String,Material> palette=new HashMap<>();
    final Mesh cube=new Box(.5f,.5f,.5f), tube=new Cylinder(2,16,.5f,1,true);
    final Node site=new Node("Cumbre Nueve");
    static final String SNOW="e5eee9", TEAL="28646b", STEEL="405663", DARK="243a49", ORANGE="ec6934", GOLD="f2b648", GLASS="83cbce";
    ObservatoryModel(AssetManager assets,Path dir){this.assets=assets;this.dir=dir;}
    static Vector3f v(double x,double y,double z){return new Vector3f((float)x,(float)y,(float)z);}
    static ColorRGBA color(String hex){int n=Integer.parseInt(hex,16);return new ColorRGBA(((n>>16)&255)/255f,((n>>8)&255)/255f,(n&255)/255f,1);}
    Material paint(String tone){return palette.computeIfAbsent(tone,key->{
        Material m=new Material(assets,"Common/MatDefs/Light/Lighting.j3md");
        m.setBoolean("UseMaterialColors",true);m.setColor("Diffuse",color(key));m.setColor("Ambient",color(key));
        m.setColor("Specular",new ColorRGBA(.14f,.17f,.18f,1));m.setFloat("Shininess",18);return m;});}
    Node group(Node p,String name,double x,double y,double z){Node n=new Node(name);p.attachChild(n);n.setLocalTranslation(v(x,y,z));return n;}
    Geometry shape(Node p,String name,Mesh mesh,Material mat,double x,double y,double z){
        Geometry g=new Geometry(name,mesh);g.setMaterial(mat);g.setLocalTranslation(v(x,y,z));p.attachChild(g);return g;}
    Geometry box(Node p,String name,String tone,double x,double y,double z,double w,double h,double d){
        Geometry g=shape(p,name,cube,paint(tone),x,y,z);g.setLocalScale(v(w,h,d));return g;}
    Geometry rod(Node p,String name,String tone,Vector3f a,Vector3f b,double diameter){
        Vector3f axis=b.subtract(a);Geometry g=shape(p,name,tube,paint(tone),0,0,0);
        g.setLocalTranslation(a.add(b).multLocal(.5f));g.setLocalScale(v(diameter,diameter,axis.length()));
        g.setLocalRotation(new Quaternion().lookAt(axis.normalizeLocal(),Math.abs(axis.y)>.95?Vector3f.UNIT_X:Vector3f.UNIT_Y));return g;}
    void pillar(Node p,String name,String tone,double x,double y,double z,double height,double diameter){rod(p,name,tone,v(x,y,z),v(x,y+height,z),diameter);}
    void save(Spatial s,String name)throws Exception{BinaryExporter.getInstance().save(s,dir.resolve(name).toFile());}
    void build()throws Exception{
        for(String sub:ListNames)Files.createDirectories(dir.resolve(sub));
        landscape();dish();buildings();tower();yard();rover();sky();sound();
        var sun=new DirectionalLight(v(.55,-.85,-.35).normalizeLocal(),new ColorRGBA(.99f,.9f,.77f,1));sun.setName("Sol de invierno");site.addLight(sun);
        var ambient=new AmbientLight(new ColorRGBA(.51f,.60f,.70f,1));ambient.setName("Luz del cielo");site.addLight(ambient);
        save(site,"Models/Cumbre.j3o");
    }
    static final String[] ListNames={"Models","Scenes","Sounds","Textures"};
    double height(double x,double z){
        double r=Math.sqrt(x*x+z*z), t=Math.min(1,Math.max(0,(r-24)/22));
        double ridge=12+8*Math.sin(.056*x+.027*z)+7*Math.cos(.047*z-.063*x)+4*Math.abs(Math.sin(.13*x-.095*z));
        return -.55+t*(ridge*Math.min(1,(r-22)/47)+1.2*Math.sin(.38*x)*Math.cos(.29*z));
    }
    void landscape() throws Exception {
        int size=129;float[] h=new float[size*size];
        for(int z=0;z<size;z++)for(int x=0;x<size;x++)h[z*size+x]=(float)height((x-64)*2,(z-64)*2);
        TerrainQuad terrain=new TerrainQuad("Macizo alpino",33,size,h);terrain.setLocalScale(2,1,2);site.attachChild(terrain);
        int resolution=512;
        BufferedImage albedo=new BufferedImage(resolution,resolution,BufferedImage.TYPE_INT_RGB);
        for(int j=0;j<resolution;j++)for(int i=0;i<resolution;i++){
            double x=(i/(resolution-1.0)-.5)*256,z=(.5-j/(resolution-1.0))*256;
            double slope=(height(x+1,z)-height(x-1,z))*.5;
            double t=Math.min(1,Math.max(0,.64+.68*slope+.08*Math.sin(x*2+z)));
            ColorRGBA c=color("657f89").interpolateLocal(color("e2e8de"),(float)t);
            albedo.setRGB(i,j,new Color(c.r,c.g,c.b).getRGB());
        }
        String key="Textures/Macizo.png";ImageIO.write(albedo,"png",dir.resolve(key).toFile());
        Material surface=new Material(assets,"Common/MatDefs/Light/Lighting.j3md");
        surface.setTexture("DiffuseMap",assets.loadTexture(key));
        terrain.setMaterial(surface);
        var r=new Random(92);
        for(int i=0;i<85;i++){
            double x=r.nextDouble()*135-67,z=r.nextDouble()*114-62;
            if(Math.hypot(x,z)<24)continue;
            double radius=.3+r.nextDouble()*1.5;
            Geometry b=shape(site,"Granito",new com.jme3.scene.shape.Sphere(4,5,1),paint(i%3==0?STEEL:"8a9c9b"),x,height(x,z),z);
            b.setLocalScale(v(radius,radius*.7,radius*.8));b.rotate(0,r.nextFloat()*5,0);
        }
    }
    void dish(){
        Node mount=group(site,"Radiotelescopio A-09",-8,0,-1);
        pillar(mount,"Cimentacion",STEEL,0,-.55,0,.9,6.6);
        pillar(mount,"Corona dentada",ORANGE,0,.35,0,.45,5);
        for(int i=0;i<24;i++){double a=i*Math.PI/12;pillar(mount,"Perno de anclaje",DARK,3*Math.cos(a),.33,3*Math.sin(a),.14,.18);}
        Node rotor=group(mount,"Azimut",0,.8,0);
        for(int sign:new int[]{-1,1}){
            rod(rotor,"Horquilla",TEAL,v(sign*2.15,0,-1.7),v(sign*2.15,5,0),.82);
            rod(rotor,"Horquilla",TEAL,v(sign*2.15,0,1.7),v(sign*2.15,5,0),.82);
            box(rotor,"Base de giro",DARK,sign*2.15,.22,0,1.25,.44,4);
        }
        rod(rotor,"Eje de elevacion",ORANGE,v(-2.8,5,0),v(2.8,5,0),1.1);
        Node bowl=group(rotor,"Reflector segmentado",0,5.4,0);bowl.rotate(.52f,0,-.22f);
        int rings=5,sectors=36;float radius=7.15f;
        for(int j=0;j<sectors;j++){
            float[] pos=new float[(rings+1)*6],norm=new float[pos.length];int[] idx=new int[rings*6];
            for(int i=0;i<=rings;i++)for(int k=0;k<2;k++){
                double r=.16+(radius-.16)*i/rings,a=2*Math.PI*(j+k)/sectors;
                Vector3f point=v(r*Math.cos(a),.058*r*r,r*Math.sin(a));
                Vector3f n=v(-.116*point.x,1,-.116*point.z).normalizeLocal();int q=(2*i+k)*3;
                pos[q]=point.x;pos[q+1]=point.y;pos[q+2]=point.z;norm[q]=n.x;norm[q+1]=n.y;norm[q+2]=n.z;
            }
            for(int i=0;i<rings;i++){int b=i*2,t=i*6;int[] face={b,b+1,b+2,b+1,b+3,b+2};System.arraycopy(face,0,idx,t,6);}
            Mesh mesh=new Mesh();mesh.setBuffer(VertexBuffer.Type.Position,3,pos);mesh.setBuffer(VertexBuffer.Type.Normal,3,norm);
            mesh.setBuffer(VertexBuffer.Type.Index,3,idx);mesh.updateBound();
            Material m=paint(j%3==0?"d6e0df":SNOW);m.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
            shape(bowl,"Panel "+(j+1),mesh,m,0,0,0);
            double a=2*Math.PI*j/sectors,b=2*Math.PI*(j+1)/sectors;
            Vector3f rim=v(radius*Math.cos(a),.058*radius*radius,radius*Math.sin(a));
            rod(bowl,"Aro perimetral",STEEL,rim,v(radius*Math.cos(b),rim.y,radius*Math.sin(b)),.12);
            if(j%3==0){rod(bowl,"Costilla trasera",STEEL,v(0,-.42,0),rim,.16);
                for(int i=0;i<rings;i++){double s=radius*i/rings,t=radius*(i+1)/rings;
                    rod(bowl,"Junta radial","95abaa",v(s*Math.cos(a),.058*s*s+.022,s*Math.sin(a)),v(t*Math.cos(a),.058*t*t+.022,t*Math.sin(a)),.044);}}
            if(j%12==0)rod(bowl,"Tripode de foco",DARK,rim,v(0,6.7,0),.14);
        }
        pillar(bowl,"Receptor",ORANGE,0,6,0,1.35,.67);
        var clip=new AnimClip("Barrido de azimut");float[] times={0,4,8};
        Quaternion[] q={new Quaternion(),new Quaternion().fromAngles(0,.65f,0),new Quaternion()};
        clip.setTracks(new AnimTrack[]{new TransformTrack(rotor,times,null,q,null)});
        var composer=new AnimComposer();composer.addAnimClip(clip);mount.addControl(composer);
    }
    void buildings()throws Exception{
        Node lab=group(site,"Laboratorio de control",6,0,-5);
        box(lab,"Zocalo",DARK,0,-.07,0,10.6,.95,6.6);box(lab,"Casco",SNOW,0,2,0,10,3.8,6);
        box(lab,"Franja inferior",TEAL,0,.72,0,10.12,.8,6.12);
        box(lab,"Cubierta plegada",STEEL,0,4.03,0,10.7,.35,6.65);
        box(lab,"Nieve en cubierta",SNOW,0,4.25,0,10.55,.14,6.52);
        for(int i=0;i<6;i++){
            box(lab,"Marco de ventana",DARK,-3.95+i*1.35,2.38,3.05,1.33,1.45,.17);
            box(lab,"Cristal termico",i%3==0?"92d2ce":GLASS,-3.95+i*1.35,2.4,3.16,1.12,1.19,.06);}
        for(int i=0;i<3;i++){box(lab,"Ventanal este",DARK,5.04,2.35,-1.9+i*1.8,.12,1.55,1.55);
            box(lab,"Cristal este",GLASS,5.13,2.35,-1.9+i*1.8,.06,1.30,1.32);}
        box(lab,"Vestibulo",ORANGE,3.85,1.65,3.38,2.1,3.3,1.25);
        box(lab,"Puerta",DARK,3.85,1.43,4.04,1.52,2.8,.10);box(lab,"Mirilla",GLASS,3.85,2.05,4.12,.94,.52,.06);
        for(int i=0;i<3;i++)box(lab,"Escalon",STEEL,3.85,-.35+i*.13,5.15-i*.37,2.5,.18,.5);
        sign(lab,"CUMBRE 09","RADIO OBSERVATORY  /  CONTROL",-4.72,3.23,3.11,7.6,.64);
        for(int i=0;i<2;i++){box(lab,"HVAC",TEAL,-3+i*2.3,4.63,-1,1.6,.72,1.2);
            for(int k=0;k<6;k++)box(lab,"Lama HVAC",DARK,-3.55+i*2.3+k*.21,4.66,-.37,.09,.43,.06);}
        Node plant=group(site,"Grupo electrogeno",8,0,3.3);
        box(plant,"Plinto",STEEL,0,-.23,0,4.6,.6,3);box(plant,"Generador",ORANGE,0,1,0,4,2.1,2.4);
        for(int i=0;i<11;i++)box(plant,"Rejilla de admision",DARK,-1.65+i*.23,1.08,1.22,.12,1.18,.06);
        pillar(plant,"Escape",DARK,1.32,1.85,0,1.9,.45);pillar(plant,"Sombrerete",STEEL,1.32,3.7,0,.17,.72);
        var puff=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<64;y++)for(int x=0;x<64;x++){
            double dx=(x-31.5)/32,dy=(y-31.5)/32;
            int alpha=(int)(225*Math.pow(Math.max(0,1-dx*dx-dy*dy),2));
            puff.setRGB(x,y,(alpha<<24)|0xffffff);}
        ImageIO.write(puff,"png",dir.resolve("Textures/Vapor.png").toFile());
        var smoke=new com.jme3.effect.ParticleEmitter("Vapor de averia",com.jme3.effect.ParticleMesh.Type.Triangle,100);
        Material pm=new Material(assets,"Common/MatDefs/Misc/Particle.j3md");pm.setTexture("Texture",assets.loadTexture("Textures/Vapor.png"));
        pm.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.Alpha);
        smoke.setMaterial(pm);smoke.setParticlesPerSec(0);smoke.setLowLife(2);smoke.setHighLife(4);smoke.setStartSize(.5f);smoke.setEndSize(1.7f);
        smoke.setStartColor(new ColorRGBA(.27f,.32f,.35f,.83f));smoke.setEndColor(new ColorRGBA(.43f,.47f,.49f,0));
        smoke.setGravity(0,0,0);smoke.getParticleInfluencer().setInitialVelocity(v(.7,1.8,.12));smoke.getParticleInfluencer().setVelocityVariation(.23f);
        plant.attachChild(smoke);smoke.setLocalTranslation(1.32f,3.95f,0);
        var panelImage=new BufferedImage(128,64,BufferedImage.TYPE_INT_RGB);
        var pg=panelImage.createGraphics();pg.setColor(new Color(32,56,78));pg.fillRect(0,0,128,64);
        pg.setColor(new Color(102,143,156));for(int i=0;i<128;i+=16)pg.drawLine(i,0,i,64);
        for(int i=0;i<64;i+=16)pg.drawLine(0,i,128,i);pg.dispose();
        ImageIO.write(panelImage,"png",dir.resolve("Textures/Celulas.png").toFile());
        var solar=new Material(assets,"Common/MatDefs/Light/Lighting.j3md");solar.setTexture("DiffuseMap",assets.loadTexture("Textures/Celulas.png"));
        Node array=group(site,"Campo fotovoltaico",0,0,-8);
        for(int i=0;i<4;i++){Geometry panel=shape(array,"Modulo solar "+i,new Box(.89f,.08f,1.35f),solar,0,1.2,-2.8*i);panel.rotate(.15f,0,.37f);
            pillar(site,"Soporte solar",STEEL,0,-.55,-8-2.8*i,1.75,.28);}
        Node annex=group(site,"Taller de mantenimiento",6,0,-13);
        box(annex,"Hangar",TEAL,0,1.65,0,8.5,4.25,5.5);box(annex,"Cubierta",SNOW,0,3.91,0,9,.35,5.92);
        for(int i=0;i<11;i++)box(annex,"Nervio de chapa",STEEL,-4+i*.78,1.6,2.79,.07,3.78,.09);
        box(annex,"Porton",DARK,4.28,1.36,0,.12,3.55,3.95);
    }
    void sign(Node n,String title,String sub,double x,double y,double z,double w,double h)throws Exception{
        BufferedImage im=new BufferedImage(1024,120,BufferedImage.TYPE_INT_RGB);
        var g=im.createGraphics();g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(24,52,61));g.fillRect(0,0,1024,120);g.setColor(new Color(244,166,55));g.fillRect(0,0,16,120);
        g.setColor(Color.WHITE);g.setFont(new Font("SansSerif",Font.BOLD,69));g.drawString(title,32,89);
        g.setFont(new Font("SansSerif",Font.BOLD,22));g.setColor(new Color(160,218,214));g.drawString(sub,510,76);g.dispose();
        String key="Textures/Cumbre09.png";ImageIO.write(im,"png",dir.resolve(key).toFile());
        Material m=new Material(assets,"Common/MatDefs/Misc/Unshaded.j3md");m.setTexture("ColorMap",assets.loadTexture(key));
        shape(n,title,new Quad((float)w,(float)h),m,x,y,z);
    }
    void tower(){
        Node tower=group(site,"Mastil de telemetria",-2,0,-12);
        for(int k=0;k<3;k++){
            double a=k*Math.PI*2/3,b=(k+1)*Math.PI*2/3;
            for(int i=0;i<7;i++){
                double y=i*1.65,r=1.1-i*.09,r2=r-.09;
                Vector3f p=v(r*Math.cos(a),y,r*Math.sin(a)),q=v(r2*Math.cos(a),y+1.65,r2*Math.sin(a));
                rod(tower,"Montante",i%2==0?ORANGE:SNOW,p,q,.15);
                rod(tower,"Diagonal",STEEL,p,v(r2*Math.cos(b),y+1.65,r2*Math.sin(b)),.075);
                rod(tower,"Travesano",DARK,p,v(r*Math.cos(b),y,r*Math.sin(b)),.08);
            }
        }
        pillar(tower,"Antena VHF",STEEL,0,11.3,0,3.3,.12);pillar(tower,"Baliza",ORANGE,0,14.6,0,.45,.37);
    }
    void yard(){
        Node road=group(site,"Acceso y plataforma",0,0,0);
        box(road,"Plataforma de carga",STEEL,0,-.37,7,15,.35,6);
        for(int i=0;i<20;i++)box(road,"Marca de seguridad",GOLD,-7+i*.73,-.18,9.78,.44,.03,.13);
        for(int i=0;i<23;i++){
            double z=10+i*1.42,x=2+2.7*Math.sin((z-10)*.095),y=height(x,z)+.12;
            box(road,"Firme de acceso","73848b",x,y,z,4.1,.19,1.65);
            if(i%2==0)box(road,"Eje de pista",SNOW,x,y+.11,z,.13,.025,.78);
            if(i%4==0)for(int s:new int[]{-1,1}){pillar(road,"Poste de nieve",ORANGE,x+s*2.45,y,z,.95,.14);pillar(road,"Reflectante",SNOW,x+s*2.45,y+.6,z,.2,.16);}
        }
        Node crane=group(site,"Grua de suministros",-4,0,7);
        pillar(crane,"Pedestal",DARK,0,-.14,0,.55,2.1);pillar(crane,"Columna",GOLD,0,.4,0,4.8,.7);
        rod(crane,"Pluma",GOLD,v(-1.35,5.25,0),v(4.5,5.85,0),.5);
        rod(crane,"Tirante",STEEL,v(0,6.5,0),v(4.5,5.85,0),.09);
        pillar(crane,"Cabeza",GOLD,0,5,0,1.5,.28);box(crane,"Contrapeso",DARK,-1.05,4.95,0,1.2,1,1.32);
        rod(crane,"Cable",DARK,v(4.2,5.8,0),v(4.2,2.75,0),.06);
        Node cargo=group(crane,"Caja de repuestos",4.2,2.04,0);
        box(cargo,"Caja",ORANGE,0,0,0,1.5,1.35,1.35);
        for(double x:new double[]{-.53,.53})box(cargo,"Cincha",DARK,x,0,0,.12,1.39,1.40);
    }
    void rover()throws Exception{
        Node car=new Node("Rover de mantenimiento");
        box(car,"Chasis",DARK,0,.66,0,2.35,.52,3.85);box(car,"Carroceria",GOLD,0,1.08,0,2.48,.67,3.66);
        box(car,"Cabina",TEAL,0,1.89,.52,2.15,1.23,1.82);box(car,"Parabrisas",GLASS,0,1.99,1.45,1.84,.77,.08);
        for(int s:new int[]{-1,1}){box(car,"Ventanilla",GLASS,s*1.09,2,.52,.05,.73,1.43);
            for(double z:new double[]{-1.17,1.17}){
                rod(car,"Neumatico",DARK,v(s*.99,.53,z),v(s*1.51,.53,z),1.05);
                rod(car,"Llanta",STEEL,v(s*1.50,.53,z),v(s*1.55,.53,z),.50);}
            box(car,"Faro",SNOW,s*.76,1.10,1.86,.42,.25,.07);}
        box(car,"Baca",STEEL,0,2.54,.52,2.34,.14,2);pillar(car,"Rotativo",ORANGE,0,2.61,.52,.30,.34);
        save(car,"Models/Rover.j3o");
    }
    void sky()throws Exception{
        int w=1024,h=512;BufferedImage im=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double u=x*Math.PI*2/w, alt=(.5-(double)y/h)*Math.PI;
            float t=(float)Math.min(1,Math.max(0,alt*1.75));
            ColorRGBA c=color("ebcfaa").interpolateLocal(color("446c89"),t);
            float clouds=(float)(Math.max(0,Math.sin(4*u+alt*19)+.65*Math.sin(7*u-alt*31)-.5)*.24*Math.exp(-Math.pow((alt-.35)*2.6,2)));
            c.interpolateLocal(color("d6dedb"),clouds);im.setRGB(x,y,new Color(c.r,c.g,c.b).getRGB());
        }
        String k="Textures/Horizonte.png";ImageIO.write(im,"png",dir.resolve(k).toFile());
        var sky=SkyFactory.createSky(assets,k,SkyFactory.EnvMapType.EquirectMap);sky.setName("Horizonte de alta montana");site.attachChild(sky);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double u=x*Math.PI*2/w,alt=(.5-(double)y/h)*Math.PI;
            float t=(float)Math.min(1,Math.max(0,.35+alt+.16*Math.sin(6*u+12*alt)+.09*Math.sin(14*u-17*alt)));
            ColorRGBA c=color("a7aab0").interpolateLocal(color("24354b"),t);im.setRGB(x,y,new Color(c.r,c.g,c.b).getRGB());
        }
        k="Textures/Borrasca.png";ImageIO.write(im,"png",dir.resolve(k).toFile());
        var weather=new Node("Frente de tormenta");
        weather.attachChild(SkyFactory.createSky(assets,k,SkyFactory.EnvMapType.EquirectMap));
        save(weather,"Models/Borrasca.j3o");
    }
    void sound()throws Exception{
        int rate=22050;byte[] pcm=new byte[rate*4];
        for(int i=0;i<pcm.length/2;i++){double t=(double)i/rate;
            short s=(short)(3200*Math.sin(2*Math.PI*55*t)+1000*Math.sin(2*Math.PI*110*t)+500*Math.sin(2*Math.PI*165*t));pcm[2*i]=(byte)s;pcm[2*i+1]=(byte)(s>>8);}
        try(var stream=new AudioInputStream(new java.io.ByteArrayInputStream(pcm),new AudioFormat(rate,16,1,true,false),pcm.length/2)){
            AudioSystem.write(stream,AudioFileFormat.Type.WAVE,dir.resolve("Sounds/Generador.wav").toFile());}
    }
}
