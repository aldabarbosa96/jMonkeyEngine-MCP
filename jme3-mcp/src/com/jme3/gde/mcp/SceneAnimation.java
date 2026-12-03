package com.jme3.gde.mcp;

import com.jme3.anim.*;
import com.jme3.animation.*;
import com.jme3.audio.AudioNode;
import com.jme3.effect.ParticleEmitter;
import com.jme3.scene.*;
import java.util.*;
import java.util.function.Function;

@SuppressWarnings("deprecation")
final class SceneAnimation {
    static final Set<String> EDITS=Set.of("edit_animation");
    private SceneAnimation() {}

    // The animation targets may belong to a document that gets closed during preview.
    private static final Map<AnimComposer,Pose> previewPoses=new WeakHashMap<>();
    private static final class Pose {
        final Map<com.jme3.anim.util.HasLocalTransform,com.jme3.math.Transform> transforms=new WeakHashMap<>();
        final Map<Geometry,float[]> morphs=new WeakHashMap<>();
        void capture(AnimClip clip) {
            for (var track:clip.getTracks()) {
                if(track instanceof TransformTrack t) transforms.computeIfAbsent(t.getTarget(),o -> o.getLocalTransform().clone());
                if(track instanceof MorphTrack m) morphs.computeIfAbsent(m.getTarget(),g -> g.getMorphState().clone());
            }
        }
        void restore() {
            transforms.forEach((target,transform)->target.setLocalTransform(transform));
            morphs.forEach(Geometry::setMorphState);
        }
    }

    static void fields(Map<String,Object> args,String... names) {
        var allowed=new HashSet<>(List.of("id","action","system"));
        Collections.addAll(allowed,names);
        for(String key:args.keySet()) if(!allowed.contains(key)) throw new IllegalArgumentException("Unexpected field: "+key);
    }

    static void inspect(Spatial owner,Map<String,Object> result) {
        var composer=owner.getControl(AnimComposer.class);
        var skin=owner.getControl(SkinningControl.class);
        var legacy=owner.getControl(AnimControl.class);
        if (composer!=null) {
            var layers=new LinkedHashMap<String,Object>();
            for(String name:composer.getLayerNames()) {
                var layer=composer.getLayer(name);
                var state=new LinkedHashMap<String,Object>();
                state.put("clip",layer.getCurrentActionName());
                state.put("time",layer.getTime());
                state.put("loop",layer.isLooping());
                state.put("joints",layer.getMask()==null || skin==null ? null : skin.getArmature().getJointList().stream()
                        .filter(layer.getMask()::contains).map(Joint::getName).toList());
                layers.put(name,state);
            }
            result.put("animComposer",Map.of("layers",layers,"clips",composer.getAnimClips().stream().map(c ->
                    Map.of("name",c.getName(),"length",c.getLength(),"tracks",c.getTracks().length)).toList()));
        }
        if (skin!=null) result.put("joints",skin.getArmature().getJointList().stream().map(j -> {
            var state=new LinkedHashMap<String,Object>();
            state.put("name",j.getName());
            state.put("parent",j.getParent()==null ? null : j.getParent().getName());
            state.put("localTransform",PropertyValues.encode(j.getLocalTransform()));
            state.put("attachment",j.peekAttachmentsNode()==null ? null : j.peekAttachmentsNode().getName());
            return state;
        }).toList());
        if (legacy!=null) {
            var clips=new TreeMap<String,Object>();
            for(String name:legacy.getAnimationNames()) {
                var anim=legacy.getAnim(name);
                clips.put(name,Map.of("length",anim.getLength(),"tracks",Arrays.stream(anim.getTracks()).map(SceneAnimation::trackInfo).toList()));
            }
            var channels=new ArrayList<Object>();
            for(int i=0;i<legacy.getNumChannels();i++) {
                var c=legacy.getChannel(i);
                var state=new LinkedHashMap<String,Object>();
                state.put("clip",c.getAnimationName()); state.put("time",c.getTime()); state.put("speed",c.getSpeed());
                state.put("loopMode",String.valueOf(c.getLoopMode())); channels.add(state);
            }
            result.put("legacyAnimation",Map.of("clips",clips,"channels",channels));
        }
    }

    private static Map<String,Object> trackInfo(Track track) {
        var result=new LinkedHashMap<String,Object>();
        result.put("type",track.getClass().getSimpleName());
        result.put("length",track.getLength());
        if(track instanceof BoneTrack b) { result.put("boneIndex",b.getTargetBoneIndex()); result.put("frames",b.getTimes().length); }
        if(track instanceof AudioTrack a) { result.put("target",a.getAudio().getName()); result.put("offset",a.getStartOffset()); }
        if(track instanceof EffectTrack e) { result.put("target",e.getEmitter().getName()); result.put("offset",e.getStartOffset()); }
        return result;
    }

    static <T extends com.jme3.scene.control.Control> T require(Spatial owner,Class<T> type) {
        T control=owner.getControl(type);
        if(control==null) throw new IllegalArgumentException("Select an object with "+type.getSimpleName());
        return control;
    }

    static SceneTools.Change edit(String tool,Spatial owner,Map<String,Object> args,Function<String,Spatial> find) {
        String action=SceneTools.string(args,"action"), id=SceneTools.string(args,"id");
        if (Set.of("renameClip","removeClip","removeLayer","updateTrack","removeTrack").contains(action))
            return AnimationEdits.prepare(owner,args,find);
        if(action.equals("layer")) {
            fields(args,"layer","joints");
            var composer=require(owner,AnimComposer.class);
            String name=SceneTools.string(args,"layer");
            var exists=composer.getLayerNames().contains(name);
            var prior=exists ? composer.getLayer(name) : null;
            if(exists && (prior.getCurrentAction()!=null || prior.getManager()!=null)) throw new IllegalStateException("Stop or release the layer before editing it");
            int position=new ArrayList<>(composer.getLayerNames()).indexOf(name);
            ArmatureMask mask=null;
            if(args.containsKey("joints")) {
                var arm=require(owner,SkinningControl.class).getArmature();
                var names=(List<?>)args.get("joints");
                mask=new ArmatureMask();
                for(var joint:names) {
                    if(!(joint instanceof String n) || arm.getJoint(n)==null) throw new IllegalArgumentException("Unknown joint: "+joint);
                    mask.addBones(arm,n);
                }
            }
            var next=mask;
            return new SceneTools.Change(id,List.of(owner),()->composer.makeLayer(name,next),
                    ()->{if(exists) composer.restoreLayer(prior,position); else composer.removeLayer(name);},true);
        }
        if(action.equals("attachJoint")) {
            fields(args,"joint");
            if (!(owner instanceof Node)) throw new IllegalArgumentException("Select the armature's node");
            var skin=require(owner,SkinningControl.class);
            String name=SceneTools.string(args,"joint");
            var joint=skin.getArmature().getJoint(name);
            if(joint==null || joint.peekAttachmentsNode()!=null) throw new IllegalArgumentException("Expected a joint without an attachment node");
            var node=new Node[1];
            return new SceneTools.Change(id,List.of(owner),()->{
                if(node[0]!=null) joint.restoreAttachmentsNode(node[0]);
                node[0]=skin.getAttachmentsNode(name);
            },()->{node[0].removeFromParent();joint.releaseAttachmentsNode(node[0]);},true);
        }
        var control=require(owner,AnimControl.class);
        var anim=control.getAnim(SceneTools.string(args,"clip"));
        if(anim==null) throw new IllegalArgumentException("Unknown legacy animation");
        if(action.equals("extract")) {
            fields(args,"clip","name","startFrame","endFrame");
            String name=SceneTools.string(args,"name");
            if(control.getAnim(name)!=null) throw new IllegalArgumentException("Animation name already exists");
            var extracted=extract(anim,name,index(args,"startFrame"),index(args,"endFrame"));
            return new SceneTools.Change(id,List.of(owner),()->control.addAnim(extracted),()->control.removeAnim(extracted),true);
        }
        boolean audio=action.equals("addAudioTrack");
        if(!audio && !action.equals("addEffectTrack")) throw new IllegalArgumentException("Unknown animation edit");
        fields(args,"clip","offset","target");
        var target=find.apply(SceneTools.string(args,"target"));
        if(!(owner instanceof Node parent) || !target.hasAncestor(parent) || !(audio ? target instanceof AudioNode : target instanceof ParticleEmitter))
            throw new IllegalArgumentException("Choose a compatible descendant of the animated model");
        SceneTools.requireEditableInstance(target);
        float offset=SceneMedia.number("offset",args.getOrDefault("offset",0),0,anim.getLength());
        var previousInfo=new TrackInfo[1];
        float rate=audio ? 0 : ((ParticleEmitter)target).getParticlesPerSec();
        var track=new Track[1];
        return new SceneTools.Change(id,List.of(owner,target),()->{
            previousInfo[0]=target.getUserData("TrackInfo");
            track[0]=audio ? new AudioTrack((AudioNode)target,anim.getLength(),offset)
                    : new EffectTrack((ParticleEmitter)target,anim.getLength(),offset);
            anim.addTrack(track[0]);
        },()->{
            anim.removeTrack(track[0]);
            target.setUserData("TrackInfo",previousInfo[0]);
            if(!audio) ((ParticleEmitter)target).setParticlesPerSec(rate);
        },true);
    }

    private static Animation extract(Animation source,String name,int first,int last) {
        if(last<=first || source.getTracks().length==0) throw new IllegalArgumentException("Expected an inclusive interval of at least two frames");
        List<Track> tracks=new ArrayList<>();
        float duration=0;
        for(var t:source.getTracks()) {
            if(!(t instanceof BoneTrack b) || last>=b.getTimes().length) throw new IllegalArgumentException("Extraction requires valid frame indices on every bone track");
            var times=Arrays.copyOfRange(b.getTimes(),first,last+1);
            for(int i=0;i<times.length;i++) times[i]-=b.getTimes()[first];
            var scales=b.getScales();
            tracks.add(new BoneTrack(b.getTargetBoneIndex(),times,Arrays.copyOfRange(b.getTranslations(),first,last+1),
                    Arrays.copyOfRange(b.getRotations(),first,last+1),scales==null ? null : Arrays.copyOfRange(scales,first,last+1)));
            duration=Math.max(duration,times[times.length-1]);
        }
        var result=new Animation(name,duration);
        result.setTracks(tracks.toArray(Track[]::new));
        return result;
    }

    static int index(Map<String,Object> args,String key) {
        Object raw=args.get(key);
        if(!(raw instanceof Number n) || n.doubleValue()!=n.intValue() || n.intValue()<0) throw new IllegalArgumentException("Invalid "+key);
        return n.intValue();
    }

    static Object preview(com.jme3.gde.core.scene.SceneApplication app,com.jme3.gde.core.scene.SceneRequest scene,Spatial owner,Map<String,Object> args) {
        String action=SceneTools.string(args,"action"), system=SceneTools.string(args,"system");
        if(!Set.of("play","stop","seek").contains(action)) throw new IllegalArgumentException("Unknown playback action");
        if(system.equals("modern")) {
            var composer=require(owner,AnimComposer.class);
            String layer=(String)args.getOrDefault("layer",AnimComposer.DEFAULT_LAYER);
            if(!composer.getLayerNames().contains(layer)) throw new IllegalArgumentException("Unknown layer");
            if(action.equals("stop")) {
                fields(args,"layer");
                composer.removeCurrentAction(layer);
                if(composer.getLayerNames().stream().allMatch(n -> composer.getCurrentAction(n)==null)) {
                    var pose=previewPoses.remove(composer);
                    if(pose!=null) pose.restore();
                }
            }
            else if(action.equals("seek")) {
                fields(args,"layer","time");
                if(composer.getCurrentAction(layer)==null) throw new IllegalStateException("Layer is stopped");
                composer.setTime(layer,SceneMedia.number("time",args.get("time"),0,(float)composer.getCurrentAction(layer).getLength()));
            } else {
                String clip=SceneTools.string(args,"clip");
                if(!composer.hasAnimClip(clip) || composer.getAnimClip(clip).getLength()<=0) throw new IllegalArgumentException("Unknown or empty clip");
                fields(args,"layer","clip","loop");
                var animation=composer.getAnimClip(clip);
                if(composer.getLayer(layer).getMask() instanceof ArmatureMask &&
                        Arrays.stream(animation.getTracks()).anyMatch(t -> !(t instanceof TransformTrack transform && transform.getTarget() instanceof Joint)))
                    throw new IllegalArgumentException("An armature mask requires joint transform tracks");
                boolean loop=(boolean)args.getOrDefault("loop",true);
                previewPoses.computeIfAbsent(composer,k->new Pose()).capture(animation);
                composer.setCurrentAction(clip,layer,loop);
            }
        } else if(system.equals("legacy")) {
            var control=require(owner,AnimControl.class);
            int i=args.containsKey("channel") ? index(args,"channel") : 0;
            if(i>control.getNumChannels() || i==control.getNumChannels() && !action.equals("play")) throw new IllegalArgumentException("Unknown channel");
            if(action.equals("play")) {
                String clip=SceneTools.string(args,"clip");
                fields(args,"channel","clip","speed","loopMode");
                if(control.getAnim(clip)==null) throw new IllegalArgumentException("Unknown legacy clip");
                float speed=SceneMedia.number("speed",args.getOrDefault("speed",1),0,Float.MAX_VALUE);
                var loop=LoopMode.valueOf((String)args.getOrDefault("loopMode","Loop"));
                var channels=SceneMedia.monitor(app).channels;
                var c=i==control.getNumChannels() ? null : control.getChannel(i);
                var next=new LegacyPlayback(scene,owner,control.getAnim(clip));
                for (var entry:channels.entrySet()) if(entry.getKey()!=c && next.overlaps(entry.getValue()))
                    throw new IllegalStateException("Media target already in use by another preview channel");
                if(c!=null) {
                    var previous=channels.remove(c);
                    if(previous!=null) {
                        previous.finish(app.getAudioRenderer());
                        next=new LegacyPlayback(scene,owner,control.getAnim(clip));
                    }
                } else c=control.createChannel();
                c.setAnim(clip,0); c.setLoopMode(loop); c.setSpeed(speed);
                next.start();
                channels.put(c,next);
            } else {
                var c=control.getChannel(i);
                if(c.getAnimationName()==null) throw new IllegalStateException("Channel is stopped");
                if(action.equals("stop")) {
                    fields(args,"channel");
                    c.reset(true);
                    var previous=SceneMedia.monitor(app).channels.remove(c);
                    if(previous!=null) previous.finish(app.getAudioRenderer());
                }
                else {
                    fields(args,"channel","time");
                    c.setTime(SceneMedia.number("time",args.get("time"),0,c.getAnimMaxTime()));
                }
            }
        } else throw new IllegalArgumentException("Unknown animation system");
        var result=new LinkedHashMap<String,Object>();
        inspect(owner,result);
        return result;
    }
}
