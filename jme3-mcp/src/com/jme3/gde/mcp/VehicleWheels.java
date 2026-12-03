package com.jme3.gde.mcp;

import com.jme3.bullet.control.VehicleControl;
import com.jme3.bullet.objects.VehicleWheel;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import java.util.*;
import java.util.function.*;

/** Wheel settings from the native Scene Explorer sheet. */
final class VehicleWheels {
    record Setting(Function<VehicleWheel,Float> get,BiConsumer<VehicleWheel,Float> set) {}
    static final Map<String,Setting> SETTINGS=Map.of(
            "radius",new Setting(VehicleWheel::getRadius,VehicleWheel::setRadius),
            "restLength",new Setting(VehicleWheel::getRestLength,VehicleWheel::setRestLength),
            "frictionSlip",new Setting(VehicleWheel::getFrictionSlip,VehicleWheel::setFrictionSlip),
            "maxSuspensionForce",new Setting(VehicleWheel::getMaxSuspensionForce,VehicleWheel::setMaxSuspensionForce),
            "maxSuspensionTravelCm",new Setting(VehicleWheel::getMaxSuspensionTravelCm,VehicleWheel::setMaxSuspensionTravelCm),
            "rollInfluence",new Setting(VehicleWheel::getRollInfluence,VehicleWheel::setRollInfluence),
            "suspensionStiffness",new Setting(VehicleWheel::getSuspensionStiffness,VehicleWheel::setSuspensionStiffness),
            "dampingCompression",new Setting(VehicleWheel::getWheelsDampingCompression,VehicleWheel::setWheelsDampingCompression),
            "dampingRelaxation",new Setting(VehicleWheel::getWheelsDampingRelaxation,VehicleWheel::setWheelsDampingRelaxation));

    static SceneTools.Change edit(Spatial owner,VehicleControl vehicle,Map<String,Object> args) {
        if (vehicle.getPhysicsSpace()!=null) throw new IllegalStateException("Stop physics before editing wheels");
        String action=SceneTools.string(args,"action");
        boolean add=action.equals("add"), remove=action.equals("remove");
        if (!add && !remove && !action.equals("update")) throw new IllegalArgumentException("Unknown wheel action");
        Object position=args.getOrDefault("index",add ? vehicle.getNumWheels() : -1);
        if (!(position instanceof Number n) || n.doubleValue()!=n.intValue() || n.intValue()<0 ||
                n.intValue()>=vehicle.getNumWheels()+(add?1:0)) throw new IllegalArgumentException("Invalid wheel index");
        int index=n.intValue();
        if (!add && (args.containsKey("location") || args.containsKey("direction") || args.containsKey("axle")))
            throw new IllegalArgumentException("Wheel mounting vectors are set at creation");
        VehicleWheel wheel;
        if (add) {
            Vector3f location=SceneTools.vector(args.get("location"));
            Vector3f direction=SceneTools.vector(args.getOrDefault("direction",List.of(0,-1,0))).normalizeLocal();
            Vector3f axle=SceneTools.vector(args.getOrDefault("axle",List.of(-1,0,0))).normalizeLocal();
            if (!direction.isUnitVector() || !axle.isUnitVector() || Math.abs(direction.dot(axle))>0.001f)
                throw new IllegalArgumentException("Suspension direction and axle must be perpendicular nonzero vectors");
            wheel=new VehicleWheel(null,location,direction,axle,1f,.5f,false);
            wheel.setFrictionSlip(vehicle.getFrictionSlip());
            wheel.setMaxSuspensionForce(vehicle.getMaxSuspensionForce());
            wheel.setMaxSuspensionTravelCm(vehicle.getMaxSuspensionTravelCm());
            wheel.setSuspensionStiffness(vehicle.getSuspensionStiffness());
            wheel.setWheelsDampingCompression(vehicle.getSuspensionCompression());
            wheel.setWheelsDampingRelaxation(vehicle.getSuspensionDamping());
        } else wheel=vehicle.getWheel(index);
        List<Runnable> apply=new ArrayList<>(),undo=new ArrayList<>();
        for (var entry:SETTINGS.entrySet()) if (args.containsKey(entry.getKey())) {
            Object value=args.get(entry.getKey());
            if (!(value instanceof Number num) || !Float.isFinite(num.floatValue()) || num.floatValue()<0 ||
                    entry.getKey().equals("radius") && num.floatValue()==0) throw new IllegalArgumentException("Invalid "+entry.getKey());
            var setting=entry.getValue();
            float previous=setting.get.apply(wheel);
            apply.add(() -> setting.set.accept(wheel,num.floatValue()));
            undo.add(() -> setting.set.accept(wheel,previous));
        }
        if (args.containsKey("front")) {
            if (!(args.get("front") instanceof Boolean front)) throw new IllegalArgumentException("Expected boolean front");
            boolean previous=wheel.isFrontWheel();
            apply.add(() -> wheel.setFrontWheel(front));
            undo.add(() -> wheel.setFrontWheel(previous));
        }
        if (remove && !apply.isEmpty()) throw new IllegalArgumentException("Unexpected settings for removal");
        if (add || remove) {
            Runnable insert=() -> vehicle.insertDetachedWheel(index,wheel);
            Runnable detach=() -> vehicle.removeWheel(index);
            apply.add(add?insert:detach);
            undo.add(add?detach:insert);
        }
        if (apply.isEmpty()) throw new IllegalArgumentException("Specify a wheel property");
        return new SceneTools.Change(SceneTools.string(args,"controlId"),List.of(owner),
                () -> apply(vehicle,apply),() -> apply(vehicle,undo.reversed()),true);
    }

    private static void apply(VehicleControl vehicle,List<Runnable> actions) {
        // History can be invoked after the user has started a new preview.
        var space=vehicle.getPhysicsSpace();
        if (space!=null) vehicle.setPhysicsSpace(null);
        try { actions.forEach(Runnable::run); }
        finally { if (space!=null) vehicle.setPhysicsSpace(space); }
    }
}
