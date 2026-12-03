package mygame;

import com.jme3.anim.AnimComposer;
import com.jme3.app.SimpleApplication;
import com.jme3.audio.AudioNode;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;

/** Automatic tour of the same five Scene Composer documents. */
public final class Main extends SimpleApplication {
    private static final String[] STAGES={"01-Llegada","02-Operacion","03-Borrasca","04-Reparacion","05-Recuperacion"};
    private static final float[][] POS={{26,17,36},{4,11,22},{21,8,19},{11,7,19},{22,14,32}};
    private static final float[][] TARGET={{0,3,-2},{-6,5,-2},{4,3,-1},{-1,2.4f,6.4f},{0,3,-2}};
    private int index;
    private float elapsed;
    private AudioNode motor;
    public static void main(String[] args) {
        Main app=new Main();
        var settings=new com.jme3.system.AppSettings(true);
        settings.setTitle("Cumbre 09");
        settings.setResolution(1100,680);
        app.setSettings(settings);
        app.setShowSettings(false);
        app.start();
    }
    @Override public void simpleInitApp() {
        com.jme3.system.NativeLibraryLoader.loadNativeLibrary("bulletjme",true);

        flyCam.setEnabled(false);
        setDisplayFps(false);
        setDisplayStatView(false);
        showStage();
    }
    @Override public void simpleUpdate(float tpf) {
        elapsed+=tpf;
        if(elapsed>=6){
            elapsed=0;
            if(index==STAGES.length-1 && Boolean.getBoolean("cumbre.once")){
                stop();
                return;
            }
            index=(index+1)%STAGES.length;
            showStage();
        }
    }
    private void showStage() {
        if(motor!=null)motor.stop();
        rootNode.detachAllChildren();
        Node scene=(Node)assetManager.loadModel("Scenes/"+STAGES[index]+".j3o");
        rootNode.attachChild(scene);
        System.out.println("Cumbre 09 / "+STAGES[index]);
        float[] p=POS[index], t=TARGET[index];
        cam.setLocation(new Vector3f(p[0],p[1],p[2]));
        cam.lookAt(new Vector3f(t[0],t[1],t[2]),Vector3f.UNIT_Y);
        cam.setFrustumPerspective(44,(float)cam.getWidth()/cam.getHeight(),.15f,450);
        if(listener!=null){
            listener.setLocation(cam.getLocation());
            listener.setRotation(cam.getRotation());
        }
        motor=(AudioNode)scene.getChild("Motor diesel");
        if(audioRenderer!=null && index!=2)motor.play();
        if(index==1 || index==4)
            scene.getChild("Radiotelescopio A-09").getControl(AnimComposer.class).setCurrentAction("Barrido de azimut");
    }

}
