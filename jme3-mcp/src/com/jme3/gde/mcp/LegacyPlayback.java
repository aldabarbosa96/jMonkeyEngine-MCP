package com.jme3.gde.mcp;

import com.jme3.animation.*;
import com.jme3.audio.*;
import com.jme3.effect.ParticleEmitter;
import com.jme3.gde.core.scene.*;
import com.jme3.scene.*;
import java.util.*;

@SuppressWarnings("deprecation")
final class LegacyPlayback {
    final SceneRequest scene;
    private final Spatial owner;
    private final String clip;
    private final List<AudioTrack> sounds=new ArrayList<>();
    private final List<EffectTrack> effects=new ArrayList<>();
    private final Map<ParticleEmitter,Runnable> restore=new IdentityHashMap<>();

    LegacyPlayback(SceneRequest scene,Spatial owner,Animation animation) {
        this.scene=scene;
        this.owner=owner;
        clip=animation.getName();
        for (var track:animation.getTracks()) {
            if (track instanceof AudioTrack sound) sounds.add(sound);
            if (track instanceof EffectTrack effect) {
                effects.add(effect);
                var e=effect.getEmitter();
                var rate=e.getParticlesPerSec();
                var cull=e.getLocalCullHint();
                var enabled=e.isEnabled();
                restore.put(e,()->{e.setParticlesPerSec(rate); e.setCullHint(cull); e.setEnabled(enabled);});
            }
        }
    }

    boolean overlaps(LegacyPlayback other) {
        return sounds.stream().anyMatch(a->other.sounds.stream().anyMatch(b->b.getAudio()==a.getAudio())) ||
                restore.keySet().stream().anyMatch(other.restore::containsKey);
    }

    boolean active(SceneApplication app,AnimChannel channel) {
        return scene==app.getCurrentSceneRequest() && clip.equals(channel.getAnimationName()) &&
                (owner==scene.getRootNode() || owner.hasAncestor((Node)scene.getRootNode()));
    }

    void start() { sounds.forEach(s->s.setPreviewPlayback(true)); }

    void stopAudio(AudioRenderer renderer) {
        if (renderer!=null) sounds.forEach(s -> {
            if (s.getAudio().getStatus()!=AudioSource.Status.Stopped) renderer.stopSource(s.getAudio());
        });
    }

    void finish(AudioRenderer renderer) {
        stopAudio(renderer);
        sounds.forEach(s->s.setPreviewPlayback(false));
        effects.forEach(EffectTrack::finishPreview);
        restore.values().forEach(Runnable::run);
    }
}
