package com.jme3.gde.mcp;

import com.jme3.app.Application;
import com.jme3.app.state.BaseAppState;
import com.jme3.audio.AudioData;
import com.jme3.audio.AudioNode;
import com.jme3.audio.AudioSource.Status;
import com.jme3.effect.ParticleEmitter;
import com.jme3.effect.ParticleMesh;
import com.jme3.effect.shapes.EmitterSphereShape;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.util.*;
import org.openide.util.Lookup;

final class SceneMedia {
    static final Set<String> EDITS = Set.of("update_audio_node", "update_particle_emitter", "replace_audio_clip");

    static Spatial create(String tool, SceneRequest scene, Map<String,Object> args) {
        String name = tool.equals("replace_audio_clip") ? "clip" : SceneTools.string(args, "name");
        var manager = scene.getManager();
        var thread = Thread.currentThread();
        var previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(Lookup.getDefault().lookup(ClassLoader.class));
            if (!tool.equals("add_particle_emitter")) {
                String asset = SceneTools.string(args, "asset");
                if (!Arrays.asList(manager.getSounds(false)).contains(asset))
                    throw new IllegalArgumentException("Choose a WAV or OGG asset from this project");
                AudioNode audio = new AudioNode(manager, asset, AudioData.DataType.Buffer);
                audio.setName(name);
                audio.setPositional(audio.getAudioData().getChannels() == 1);
                return audio;
            }
            var emitter = new ParticleEmitter(name, ParticleMesh.Type.Triangle, 200);
            emitter.setShape(new EmitterSphereShape(Vector3f.ZERO, 1));
            emitter.setGravity(Vector3f.ZERO);
            emitter.setLowLife(5);
            emitter.setHighLife(10);
            emitter.getParticleInfluencer().setInitialVelocity(Vector3f.ZERO);
            emitter.setMaterial(new Material(manager, "Common/MatDefs/Misc/Particle.j3md"));
            return emitter;
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    static SceneTools.Change replaceClip(String id,Spatial owner,AudioNode clip) {
        var node=requireAudio(owner);
        var data=node.getAudioData();
        var key=node.getAudioKey();
        // A newly created native AudioNode can have no clip; undo restores that state.
        float offset=node.getTimeOffset();
        boolean positional=node.isPositional();
        return new SceneTools.Change(id,List.of(node),
                () -> swap(node,clip.getAudioData(),clip.getAudioKey(),0,positional && clip.getAudioData().getChannels()==1),
                () -> swap(node,data,key,offset,positional),true);
    }
    private static void swap(AudioNode node,AudioData data,com.jme3.audio.AudioKey key,float offset,boolean positional) {
        if (node.getStatus()!=Status.Stopped) node.stop();
        node.replaceStoppedClip(data,key);
        node.setPositional(positional);
        node.setTimeOffset(offset);
    }

    static void inspect(Spatial target, Map<String,Object> result,com.jme3.gde.core.assets.ProjectAssetManager manager) {
        if (target instanceof AudioNode a) {
            var values = audioSettings(a);
            values.put("asset", a.getAudioKey() == null ? null : a.getAudioKey().getName());
            values.put("status", a.getStatus().name());
            values.put("channels",a.getAudioData()==null ? 0 : a.getAudioData().getChannels());
            for (String key : List.of("dryFilter","reverbFilter")) {
                if (values.get(key) instanceof com.jme3.audio.LowPassFilter f)
                    values.put(key,Map.of("volume",f.getVolume(),"highFreqVolume",f.getHighFreqVolume()));
                else if (values.get(key)!=null) values.put(key,values.get(key).getClass().getName());
            }
            result.put("audio", values);
        } else if (target instanceof ParticleEmitter e) {
            var values = particleSettings(e);
            values.put("shape",ParticleSettings.describe(e.getShape()));
            var influencer=e.getParticleInfluencer();
            values.put("influencer",manager.getClassLoaders().contains(influencer.getClass().getClassLoader()) ?
                    Map.of("type","project","className",influencer.getClass().getName(),"properties",ProjectTypes.inspect(manager,influencer)) :
                    ParticleSettings.describe(influencer));
            values.put("visible", e.getNumVisibleParticles());
            result.put("emitter", values);
        }
    }

    private static Map<String,Object> audioSettings(AudioNode a) {
        var settings = new LinkedHashMap<String,Object>(Map.of("volume", a.getVolume(), "pitch", a.getPitch(),
                "looping", a.isLooping(), "positional", a.isPositional(),
                "refDistance", a.getRefDistance(), "maxDistance", a.getMaxDistance()));
        settings.put("timeOffset",a.getTimeOffset());
        settings.put("directional",a.isDirectional());
        settings.put("direction",xyz(a.getDirection()));
        settings.put("velocity",xyz(a.getVelocity()));
        settings.put("velocityFromTranslation",a.isVelocityFromTranslation());
        settings.put("innerAngle",a.getInnerAngle());
        settings.put("outerAngle",a.getOuterAngle());
        settings.put("reverbEnabled",a.isReverbEnabled());
        settings.put("dryFilter",a.getDryFilter());
        settings.put("reverbFilter",a.getReverbFilter());
        return settings;
    }

    static List<Float> xyz(Vector3f v) { return v==null ? null : List.of(v.x,v.y,v.z); }
    private static List<Float> rgba(ColorRGBA c) { return List.of(c.r,c.g,c.b,c.a); }

    private static Map<String,Object> particleSettings(ParticleEmitter e) {
        Vector3f g = e.getGravity();
        var values = new LinkedHashMap<String,Object>();
        values.put("enabled", e.isEnabled());
        values.put("capacity", e.getMaxNumParticles());
        values.put("rate", e.getParticlesPerSec());
        values.put("lowLife", e.getLowLife());
        values.put("highLife", e.getHighLife());
        values.put("startSize", e.getStartSize());
        values.put("endSize", e.getEndSize());
        values.put("startColor", rgba(e.getStartColor()));
        values.put("endColor", rgba(e.getEndColor()));
        values.put("gravity", List.of(g.x,g.y,g.z));
        values.put("worldSpace",e.isInWorldSpace());
        values.put("meshType",e.getMeshType().name());
        values.put("faceNormal",xyz(e.getFaceNormal()));
        values.put("rotateSpeed",e.getRotateSpeed());
        values.put("randomAngle",e.isRandomAngle());
        values.put("randomImage",e.isSelectRandomImage());
        values.put("facingVelocity",e.isFacingVelocity());
        values.put("imagesX",e.getImagesX());
        values.put("imagesY",e.getImagesY());
        values.put("shape",e.getShape());
        values.put("influencer",e.getParticleInfluencer());
        return values;
    }

    static SceneTools.Change edit(String tool, String id, Spatial target, Map<String,Object> args,java.util.function.Function<String,Spatial> find,
            com.jme3.gde.core.assets.ProjectAssetManager manager) {
        if (args.size() == 1) throw new IllegalArgumentException("Supply at least one setting");
        boolean audio = tool.equals("update_audio_node");
        Map<String,Object> before = audio ? audioSettings(requireAudio(target)) : particleSettings(requireEmitter(target));
        // Snapshot only changed fields. Reallocating an unchanged emitter capacity clears live particles.
        var after = new LinkedHashMap<String,Object>();
        for (var entry : args.entrySet()) {
            String key = entry.getKey();
            if (key.equals("id")) continue;
            if (!before.containsKey(key)) throw new IllegalArgumentException("Invalid field for this object: "+key);
            Object raw = entry.getValue();
            Object value = switch (key) {
                case "meshType" -> ParticleMesh.Type.valueOf((String)raw).name();
                case "shape" -> ParticleSettings.shape(raw,find);
                case "influencer" -> ParticleSettings.influencer(raw,manager,id,target);
                case "imagesX","imagesY" -> {
                    float count=number(key,raw,1,1024);
                    if (count!=((Number)raw).doubleValue() || count!=(int)count) throw new IllegalArgumentException("Expected integer atlas dimension");
                    yield (int)count;
                }
                case "rotateSpeed" -> number(key,raw,-Float.MAX_VALUE,Float.MAX_VALUE);
                case "dryFilter","reverbFilter" -> {
                    if (raw==null) yield null;
                    if (!(raw instanceof Map<?,?> m)) throw new IllegalArgumentException("Expected low-pass filter");
                    yield new com.jme3.audio.LowPassFilter(number("volume",m.get("volume"),0,1),number("highFreqVolume",m.get("highFreqVolume"),0,1));
                }
                case "innerAngle","outerAngle" -> number(key,raw,0,360);
                case "timeOffset" -> number(key,raw,0,requireAudio(target).getAudioData().getDuration());
                case "direction","velocity","faceNormal" -> {
                    if (raw==null && key.equals("faceNormal")) yield null;
                    var vector=SceneTools.vector(raw);
                    if (!key.equals("velocity") && vector.lengthSquared()==0) throw new IllegalArgumentException("Expected nonzero direction");
                    yield xyz(key.equals("velocity") ? vector : vector.normalizeLocal());
                }
                case "enabled", "looping", "positional","directional","reverbEnabled","velocityFromTranslation","randomAngle","randomImage","worldSpace","facingVelocity" -> {
                    if (!(raw instanceof Boolean)) throw new IllegalArgumentException("Expected boolean for " + key);
                    yield raw;
                }
                case "capacity" -> {
                    float count = number(key, raw, 1, 100000);
                    if (((Number)raw).doubleValue() != (int)count) throw new IllegalArgumentException("Expected integer capacity");
                    yield (int)count;
                }
                case "pitch" -> number(key,raw,.5f,2);
                case "lowLife", "highLife", "refDistance", "maxDistance" -> number(key,raw,Float.MIN_NORMAL,Float.MAX_VALUE);
                case "rate" -> number(key,raw,0,100000);
                case "volume", "startSize", "endSize" -> number(key,raw,0,Float.MAX_VALUE);
                case "gravity" -> {
                    var v = SceneTools.vector(raw);
                    yield List.of(v.x,v.y,v.z);
                }
                case "startColor", "endColor" -> {
                    if (!(raw instanceof List<?> list) || list.size()!=4) throw new IllegalArgumentException("Expected linear RGBA");
                    yield list.stream().map(n -> number(key,n,0,1)).toList();
                }
                default -> throw new IllegalArgumentException("Unknown setting " + key);
            };
            after.put(key,value);
        }
        var merged = new HashMap<>(before);
        merged.putAll(after);
        if (audio) {
            ordered(merged,"refDistance","maxDistance");
            ordered(merged,"innerAngle","outerAngle");
            var data = requireAudio(target).getAudioData();
            if (Boolean.TRUE.equals(after.get("positional")) && data != null && data.getChannels()!=1)
                throw new IllegalArgumentException("Positional playback requires mono audio");
        } else ordered(merged,"lowLife","highLife");
        before.keySet().retainAll(after.keySet());
        return new SceneTools.Change(id,List.of(target),() -> apply(target,after),() -> apply(target,before),true);
    }

    private static void ordered(Map<String,Object> values, String low, String high) {
        if ((float)values.get(low) > (float)values.get(high))
            throw new IllegalArgumentException(low + " must be at most " + high);
    }

    static float number(String key,Object raw,float min,float max) {
        if (!(raw instanceof Number n) || !Float.isFinite(n.floatValue()) || n.floatValue()<min || n.floatValue()>max)
            throw new IllegalArgumentException("Out-of-range number for " + key);
        return n.floatValue();
    }

    private static ColorRGBA color(Object value) {
        var c = (List<?>)value;
        return new ColorRGBA((float)c.get(0),(float)c.get(1),(float)c.get(2),(float)c.get(3));
    }

    private static void apply(Spatial target, Map<String,Object> settings) {
        if (target instanceof AudioNode a) {
            settings.forEach((key,v) -> {
                switch (key) {
                    case "directional" -> a.setDirectional((boolean)v);
                    case "velocityFromTranslation" -> a.setVelocityFromTranslation((boolean)v);
                    case "reverbEnabled" -> a.setReverbEnabled((boolean)v);
                    case "timeOffset" -> a.setTimeOffset((float)v);
                    case "direction" -> a.setDirection(SceneTools.vector(v));
                    case "velocity" -> a.setVelocity(SceneTools.vector(v));
                    case "innerAngle" -> a.setInnerAngle((float)v);
                    case "outerAngle" -> a.setOuterAngle((float)v);
                    case "dryFilter" -> a.setDryFilter((com.jme3.audio.Filter)v);
                    case "reverbFilter" -> a.setReverbFilter((com.jme3.audio.Filter)v);
                    case "looping" -> a.setLooping((boolean)v);
                    case "positional" -> a.setPositional((boolean)v);
                    case "pitch" -> a.setPitch((float)v);
                    case "volume" -> a.setVolume((float)v);
                    case "refDistance" -> a.setRefDistance((float)v);
                    case "maxDistance" -> a.setMaxDistance((float)v);
                }
            });
        } else {
            var e = requireEmitter(target);
            settings.forEach((key,v) -> {
                switch (key) {
                    case "shape" -> e.setShape((com.jme3.effect.shapes.EmitterShape)v);
                    case "influencer" -> e.setParticleInfluencer((com.jme3.effect.influencers.ParticleInfluencer)v);
                    case "meshType" -> e.setMeshType(ParticleMesh.Type.valueOf((String)v));
                    case "worldSpace" -> e.setInWorldSpace((boolean)v);
                    case "faceNormal" -> e.setFaceNormal(v==null ? null : SceneTools.vector(v));
                    case "rotateSpeed" -> e.setRotateSpeed((float)v);
                    case "randomAngle" -> e.setRandomAngle((boolean)v);
                    case "randomImage" -> e.setSelectRandomImage((boolean)v);
                    case "facingVelocity" -> e.setFacingVelocity((boolean)v);
                    case "imagesX" -> e.setImagesX((int)v);
                    case "imagesY" -> e.setImagesY((int)v);
                    case "enabled" -> e.setEnabled((boolean)v);
                    case "capacity" -> e.setNumParticles((int)v);
                    case "rate" -> e.setParticlesPerSec((float)v);
                    case "lowLife" -> e.setLowLife((float)v);
                    case "highLife" -> e.setHighLife((float)v);
                    case "startSize" -> e.setStartSize((float)v);
                    case "endSize" -> e.setEndSize((float)v);
                    case "startColor" -> e.setStartColor(color(v));
                    case "endColor" -> e.setEndColor(color(v));
                    case "gravity" -> e.setGravity(SceneTools.vector(v));
                }
            });
        }
    }

    private static ParticleEmitter requireEmitter(Spatial target) {
        if (target instanceof ParticleEmitter emitter) return emitter;
        throw new IllegalArgumentException("Select a ParticleEmitter");
    }
    private static AudioNode requireAudio(Spatial target) {
        if (target instanceof AudioNode audio) return audio;
        throw new IllegalArgumentException("Select an AudioNode");
    }

    static Object preview(String tool, SceneApplication app, SceneRequest scene, Spatial target, String action) {
        if (tool.equals("preview_particles")) {
            var emitters=new ArrayList<ParticleEmitter>();
            target.depthFirstTraversal(s -> { if(s instanceof ParticleEmitter e) emitters.add(e); });
            if (emitters.isEmpty()) throw new IllegalArgumentException("No emitters in this branch");
            for (var e:emitters) switch(action) {
                case "emit" -> e.emitAllParticles();
                case "clear" -> e.killAllParticles();
                default -> throw new IllegalArgumentException("Use emit or clear");
            }
            return Map.of("emitters",emitters.size(),"visible",emitters.stream().mapToInt(ParticleEmitter::getNumVisibleParticles).sum());
        }
        var a = requireAudio(target);
        if (app.getAudioRenderer()==null || a.getAudioData()==null)
            throw new IllegalStateException("Audio preview requires SDK audio output and a loaded sound");
        switch (action) {
            case "play" -> {
                a.play();
                if (a.getStatus()!=Status.Playing) throw new IllegalStateException("Audio output could not start this source");
                monitor(app).sources.put(a,scene);
            }
            case "pause" -> a.pause();
            case "stop" -> a.stop();
            default -> throw new IllegalArgumentException("Use play, pause or stop");
        }
        return Map.of("status",a.getStatus().name());
    }

    static PreviewMonitor monitor(SceneApplication app) {
        var monitor=app.getStateManager().getState(PreviewMonitor.class);
        if(monitor==null) {
            monitor=new PreviewMonitor(app);
            app.getStateManager().attach(monitor);
        }
        return monitor;
    }

    // Audio sources keep playing after a spatial is detached. Track previews on the render thread.
    static final class PreviewMonitor extends BaseAppState implements com.jme3.gde.core.scene.SceneListener {
        final Map<com.jme3.animation.AnimChannel,LegacyPlayback> channels=new java.util.concurrent.ConcurrentHashMap<>();
        private final SceneApplication app;
        private final Map<AudioNode,SceneRequest> sources = new java.util.concurrent.ConcurrentHashMap<>();
        PreviewMonitor(SceneApplication app) { this.app = app; }
        @Override public void update(float tpf) {
            sources.entrySet().removeIf(entry -> {
                var a = entry.getKey();
                if (a.getStatus()==Status.Stopped) return true;
                var scene = entry.getValue();
                if (scene==app.getCurrentSceneRequest() && (a==scene.getRootNode() || a.hasAncestor((Node)scene.getRootNode()))) return false;
                a.stop();
                return true;
            });
            channels.entrySet().removeIf(entry -> {
                var preview=entry.getValue();
                if (preview.active(app,entry.getKey())) return false;
                preview.finish(app.getAudioRenderer());
                return true;
            });
            if (sources.isEmpty() && channels.isEmpty()) app.getStateManager().detach(this);
        }
        @Override protected void initialize(Application application) { app.addSceneListener(this); }
        @Override public void sceneOpened(SceneRequest request) {}
        @Override public void previewCreated(com.jme3.gde.core.scene.PreviewRequest request) {}
        @Override public void sceneClosed(SceneRequest request) {
            channels.values().forEach(p -> { if(p.scene==request) p.stopAudio(app.getAudioRenderer()); });
            // Canvas may stop producing frames as soon as the viewer closes. The native audio
            // renderer synchronizes stopSource with its decoder and needs no scene-graph access.
            sources.forEach((source,document) -> {
                if(document==request && sources.remove(source,document)) app.getAudioRenderer().stopSource(source);
            });
        }
        @Override protected void cleanup(Application application) {
            app.removeSceneListener(this);
            sources.keySet().forEach(AudioNode::stop);
            sources.clear();
            channels.values().forEach(p->p.finish(app.getAudioRenderer()));
            channels.clear();
        }
        @Override protected void onEnable() {}
        @Override protected void onDisable() {}
    }
}
