package com.jme3.gde.mcp;

import com.jme3.anim.*;
import com.jme3.animation.*;
import com.jme3.audio.AudioNode;
import com.jme3.effect.ParticleEmitter;
import com.jme3.scene.*;
import java.util.*;
import java.util.function.Function;

@SuppressWarnings("deprecation")
final class AnimationEdits {
    private AnimationEdits() {}

    static SceneTools.Change prepare(Spatial owner,Map<String,Object> args,Function<String,Spatial> find) {
        String action=SceneTools.string(args,"action"), id=SceneTools.string(args,"id");
        if(action.equals("removeLayer")) {
            SceneAnimation.fields(args,"layer");
            var c=SceneAnimation.require(owner,AnimComposer.class);
            String name=SceneTools.string(args,"layer");
            if(name.equals(AnimComposer.DEFAULT_LAYER) || !c.getLayerNames().contains(name)) throw new IllegalArgumentException("Choose a non-default layer");
            var layer=c.getLayer(name);
            if(layer.getCurrentAction()!=null || layer.getManager()!=null) throw new IllegalStateException("Stop or release the layer first");
            int index=new ArrayList<>(c.getLayerNames()).indexOf(name);
            return new SceneTools.Change(id,List.of(owner),()->c.removeLayer(name),()->c.restoreLayer(layer,index),true);
        }
        String clip=SceneTools.string(args,"clip");
        boolean rename=action.equals("renameClip");
        String name=rename ? SceneTools.string(args,"name") : null;
        if(action.equals("removeClip") || rename) {
            SceneAnimation.fields(args,rename ? new String[]{"clip","name"} : new String[]{"clip"});
            String system=SceneTools.string(args,"system");
            if(system.equals("modern")) {
                var c=SceneAnimation.require(owner,AnimComposer.class);
                if(!c.hasAnimClip(clip) || rename && (c.hasAnimClip(name) || c.hasAction(name))) throw new IllegalArgumentException("Unknown clip or duplicate name");
                for(String layer:c.getLayerNames()) if(clip.equals(c.getLayer(layer).getCurrentActionName())) throw new IllegalStateException("Stop the clip first");
                var original=c.getAnimClip(clip);
                var cached=c.getAction(clip);
                var next=rename ? new AnimClip(name) : null;
                if(rename) next.setTracks(original.getTracks());
                return new SceneTools.Change(id,List.of(owner),()->{
                    c.removeAnimClip(original); c.removeAction(clip);
                    if(rename) c.addAnimClip(next);
                },()->{
                    if(rename) { c.removeAnimClip(next); c.removeAction(name); }
                    c.addAnimClip(original); if(cached!=null) c.addAction(clip,cached);
                },true);
            }
            if(!system.equals("legacy")) throw new IllegalArgumentException("Choose modern or legacy");
        }
        var c=SceneAnimation.require(owner,AnimControl.class);
        var original=c.getAnim(clip);
        if(original==null || rename && c.getAnim(name)!=null) throw new IllegalArgumentException("Unknown clip or duplicate name");
        for(int i=0;i<c.getNumChannels();i++) if(clip.equals(c.getChannel(i).getAnimationName())) throw new IllegalStateException("Stop the channel first");
        var retained=new ArrayList<>(Arrays.asList(original.getTracks()));
        List<Track> removed=new ArrayList<>();
        if(action.equals("updateTrack") || action.equals("removeTrack")) {
            int index=SceneAnimation.index(args,"track");
            if(index>=retained.size()) throw new IllegalArgumentException("Unknown track index");
            if(action.equals("updateTrack")) return updateTrack(owner,id,retained.get(index),args,find);
            SceneAnimation.fields(args,"clip","track");
            removed.add(retained.remove(index));
        } else if(!rename) removed.addAll(retained);
        var next=action.equals("removeClip") ? null : new Animation(rename ? name : clip,original.getLength());
        if(next!=null) next.setTracks(retained.toArray(Track[]::new));
        var detach=new ArrayList<Runnable>(); var restore=new ArrayList<Runnable>();
        for(var t:removed) {
            Spatial target=t instanceof AudioTrack a ? a.getAudio() : t instanceof EffectTrack e ? e.getEmitter() : null;
            if(target==null) continue;
            SceneTools.requireEditableInstance(target);
            TrackInfo info=target.getUserData("TrackInfo");
            if(info==null || !info.getTracks().contains(t)) continue;
            int index=info.getTracks().indexOf(t);
            float oldRate=target instanceof ParticleEmitter e ? e.getParticlesPerSec() : 0;
            detach.add(()->{
                info.getTracks().remove(t);
                if(info.getTracks().isEmpty()) {
                    target.setUserData("TrackInfo",null);
                    if(t instanceof EffectTrack e) e.getEmitter().setParticlesPerSec(e.getEmissionRate());
                }
            });
            restore.add(()->{
                info.getTracks().add(Math.min(index,info.getTracks().size()),t);
                target.setUserData("TrackInfo",info);
                if(target instanceof ParticleEmitter e) e.setParticlesPerSec(oldRate);
            });
        }
        return new SceneTools.Change(id,List.of(owner),()->{
            c.removeAnim(original); if(next!=null) c.addAnim(next); detach.forEach(Runnable::run);
        },()->{
            if(next!=null) c.removeAnim(next); c.addAnim(original); restore.forEach(Runnable::run);
        },true);
    }

    private static SceneTools.Change updateTrack(Spatial owner,String id,Track t,Map<String,Object> args,Function<String,Spatial> find) {
        SceneAnimation.fields(args,"clip","track","offset","target");
        boolean audio=t instanceof AudioTrack;
        if(!audio && !(t instanceof EffectTrack) || !args.containsKey("offset") && !args.containsKey("target"))
            throw new IllegalArgumentException("Choose an audio/effect track and supply offset or target");
        var a=audio ? (AudioTrack)t : null;
        var e=audio ? null : (EffectTrack)t;
        Spatial before=audio ? a.getAudio() : e.getEmitter();
        Spatial after=args.containsKey("target") ? find.apply(SceneTools.string(args,"target")) : before;
        if(!(owner instanceof Node n) || !after.hasAncestor(n) || !(audio ? after instanceof AudioNode : after instanceof ParticleEmitter))
            throw new IllegalArgumentException("Choose a compatible target in this model");
        SceneTools.requireEditableInstance(before); SceneTools.requireEditableInstance(after);
        float oldOffset=audio ? a.getStartOffset() : e.getStartOffset();
        float offset=args.containsKey("offset") ? SceneMedia.number("offset",args.get("offset"),0,t.getLength()) : oldOffset;
        java.util.function.BiConsumer<Spatial,Float> apply=(target,time)->{
            if(audio) {
                if(a.getAudio()!=target) a.setAudio((AudioNode)target);
                a.setStartOffset(time);
            } else {
                if(e.getEmitter()!=target) {
                    var previous=e.getEmitter();
                    float rate=e.getEmissionRate();
                    e.setEmitter((ParticleEmitter)target);
                    if(previous.getUserData("TrackInfo")==null) previous.setParticlesPerSec(rate);
                }
                e.setStartOffset(time);
            }
        };
        return new SceneTools.Change(id,List.of(owner,before,after),()->apply.accept(after,offset),()->apply.accept(before,oldOffset),true);
    }
}
