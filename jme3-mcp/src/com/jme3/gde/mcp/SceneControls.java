package com.jme3.gde.mcp;

import com.jme3.bullet.BulletAppState;
import com.jme3.bullet.collision.shapes.CapsuleCollisionShape;
import com.jme3.bullet.control.CharacterControl;
import com.jme3.bullet.control.GhostControl;
import com.jme3.bullet.control.VehicleControl;
import com.jme3.bullet.collision.shapes.BoxCollisionShape;
import com.jme3.bullet.control.PhysicsControl;
import com.jme3.bullet.control.RigidBodyControl;
import com.jme3.cinematic.MotionPath;
import com.jme3.cinematic.events.MotionEvent;
import com.jme3.gde.core.scene.SceneApplication;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;
import com.jme3.scene.control.Control;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.function.Consumer;

/** Native scene controls. Control identities and mutations belong to the render thread. */
final class SceneControls {
    static final Set<String> EDITS = Set.of("add_scene_control","update_scene_control","remove_scene_control",
            "reorder_scene_control","edit_vehicle_wheel");
    // A Minie body may receive a new native handle (and hash code) when its mass changes.
    private final Map<String,WeakReference<Control>> controlsById = new HashMap<>();

    private String id(Control control) {
        var entries = controlsById.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Control known = entry.getValue().get();
            if (known == control) return entry.getKey();
            if (known == null) entries.remove();
        }
        String id = UUID.randomUUID().toString();
        controlsById.put(id,new WeakReference<>(control));
        return id;
    }

    List<Map<String,Object>> inspect(com.jme3.gde.core.assets.ProjectAssetManager manager,Spatial owner) {
        var result = new ArrayList<Map<String,Object>>();
        for (int i = 0; i < owner.getNumControls(); i++) {
            var c = owner.getControl(i);
            var fields = new LinkedHashMap<String,Object>();
            fields.put("controlId",id(c));
            fields.put("class",c.getClass().getName());
            fields.put("projectProperties",ProjectTypes.inspect(manager,c));
            fields.put("index",i);
            if (c instanceof PhysicsControl p) fields.put("enabled",p.isEnabled());
            if (c instanceof com.jme3.scene.control.AbstractControl a) fields.put("enabled",a.isEnabled());
            var collision = collisionObject(c);
            if (collision != null) {
                fields.put("shape",collision.getCollisionShape().getClass().getSimpleName());
                fields.put("collisionGroup",collision.getCollisionGroup());
                fields.put("collideWithGroups",collision.getCollideWithGroups());
            }
            if (c instanceof com.jme3.bullet.objects.PhysicsRigidBody b) {
                fields.put("gravity",xyz(b.getGravity(null)));
                fields.put("protectGravity",b.isGravityProtected());
                fields.put("mass",b.getMass());
                fields.put("friction",b.getFriction());
                fields.put("restitution",b.getRestitution());
                fields.put("kinematic",b.isKinematic());
                fields.put("linearDamping",b.getLinearDamping());
                fields.put("angularDamping",b.getAngularDamping());
                fields.put("shape",b.getCollisionShape().getClass().getSimpleName());
            } else if (c instanceof CharacterControl character) {
                var body = character.getCharacter();
                fields.put("gravity",xyz(body.getGravity(null)));
                fields.put("stepHeight",body.getStepHeight());
                fields.put("jumpSpeed",body.getJumpSpeed());
                fields.put("fallSpeed",body.getFallSpeed());
                fields.put("maxSlope",body.getMaxSlope());
                if (body.getCollisionShape() instanceof CapsuleCollisionShape capsule) {
                    fields.put("radius",capsule.getRadius());
                    fields.put("height",capsule.getHeight());
                }
            } else if (c instanceof GhostControl ghost) {
                if (ghost.getPhysicsSpace()!=null) fields.put("overlapCount",ghost.getOverlappingCount());
            }
            if (c instanceof VehicleControl vehicle) {
                fields.put("frictionSlip",vehicle.getFrictionSlip());
                fields.put("suspensionStiffness",vehicle.getSuspensionStiffness());
                fields.put("suspensionCompression",vehicle.getSuspensionCompression());
                fields.put("suspensionDamping",vehicle.getSuspensionDamping());
                fields.put("maxSuspensionTravelCm",vehicle.getMaxSuspensionTravelCm());
                fields.put("maxSuspensionForce",vehicle.getMaxSuspensionForce());
                var wheels = new ArrayList<Map<String,Object>>();
                for (int w=0;w<vehicle.getNumWheels();w++) {
                    var wheel=vehicle.getWheel(w);
                    var item=new LinkedHashMap<String,Object>(Map.of("index",w,"location",xyz(wheel.getLocation(null)),"front",wheel.isFrontWheel(),
                            "direction",xyz(wheel.getDirection(null)),"axle",xyz(wheel.getAxle(null))));
                    VehicleWheels.SETTINGS.forEach((key,setting) -> item.put(key,setting.get().apply(wheel)));
                    wheels.add(item);
                }
                fields.put("wheels",wheels);
            } else if (c instanceof MotionEvent m) {
                fields.put("playState",m.getPlayState().name());
                fields.put("speed",m.getSpeed());
                var points = new ArrayList<List<Float>>();
                var path = m.getPath();
                for (int j = 0; path != null && j < path.getNbWayPoints(); j++) {
                    var v = path.getWayPoint(j);
                    points.add(List.of(v.x,v.y,v.z));
                }
                fields.put("waypoints",points);
            }
            result.add(fields);
        }
        return result;
    }

    static Object preview(SceneApplication app, SceneRequest scene, String tool, Map<String,Object> args) throws Exception {
        return SceneTools.onEdt(() -> {
            if (app.getCurrentSceneRequest() != scene) throw new IllegalStateException("Scene changed");
            if (tool.equals("set_physics_preview")) {
                if (!(args.get("enabled") instanceof Boolean enabled)) throw new IllegalArgumentException("Expected boolean");
                SceneTools.render(app, () -> {
                    SceneTools.requireActive(app,scene);
                    if (enabled) loadPhysics();
                    return null;
                });
                app.setPhysicsEnabled(enabled);
            }
            return SceneTools.render(app, () -> {
                SceneTools.requireActive(app,scene);
                var state = app.getStateManager().getState(BulletAppState.class);
                boolean running = state != null && state.getPhysicsSpace() != null;
                if (args.containsKey("enabled") && !args.get("enabled").equals(running))
                    throw new IllegalStateException("SDK could not change physics preview");
                return Map.of("enabled",running);
            });
        });
    }

    private static void loadPhysics() {
        com.jme3.system.NativeLibraryLoader.loadNativeLibrary("bulletjme",true);
    }

    Control find(Spatial owner,String key) {
        var ref=controlsById.get(key);
        Control control=ref==null ? null : ref.get();
        for (int i=0;i<owner.getNumControls();i++) if (owner.getControl(i)==control) return control;
        throw new IllegalArgumentException("Unknown control on this object");
    }

    static int previewBranch(Spatial target,boolean enabled) {
        int[] count={0};
        target.depthFirstTraversal(spatial -> {
            for (int i=0;i<spatial.getNumControls();i++) {
                var c=spatial.getControl(i);
                if (c instanceof MotionEvent m) m.setEnabled(enabled);
                else if (c instanceof com.jme3.scene.control.AbstractControl a) a.setEnabled(enabled);
                else continue;
                count[0]++;
            }
        });
        return count[0];
    }

    SceneTools.Change edit(SceneRequest scene,String tool, Spatial owner, Map<String,Object> args) {
        boolean create = tool.equals("add_scene_control");
        if (args.containsKey("collisionShape") && args.containsKey("boxHalfExtents"))
            throw new IllegalArgumentException("Specify one collision shape");
        if (args.containsKey("mass") && (args.containsKey("collisionShape") || args.containsKey("boxHalfExtents")))
            throw new IllegalArgumentException("Set the collision shape and mass in separate edits");
        Control c;
        int index;
        if (create) {
            index = owner.getNumControls();
            c = create(scene,owner,args);
        } else {
            String key = SceneTools.string(args,"controlId");
            var reference = controlsById.get(key);
            Control known = reference == null ? null : reference.get();
            for (index = 0; index < owner.getNumControls(); index++)
                if (known == owner.getControl(index)) break;
            if (index == owner.getNumControls()) throw new IllegalArgumentException("Unknown control on this object");
            c = owner.getControl(index);
        }
        final int slot = index;
        if (tool.equals("edit_vehicle_wheel")) {
            if (!(c instanceof VehicleControl vehicle)) throw new IllegalArgumentException("Select a vehicle control");
            return VehicleWheels.edit(owner,vehicle,args);
        }
        var edits = new ArrayList<Update>();
        if (tool.equals("reorder_scene_control")) {
            int next=integer(args.get("index"));
            if (next<0 || next>=owner.getNumControls()) throw new IllegalArgumentException("Invalid control index");
            edits.add(new Update(() -> move(owner,c,next),() -> move(owner,c,slot)));
        } else if (tool.equals("remove_scene_control")) {
            edits.add(new Update(() -> detach(owner,c), () -> attach(owner,c,slot)));
        } else {
            for (var entry : args.entrySet()) {
                String field = entry.getKey();
                if (Set.of("id","type","controlId").contains(field)) continue;
                if (field.equals("className") && "project".equals(args.get("type"))) continue;
                if (create && c instanceof CharacterControl && Set.of("radius","height","stepHeight").contains(field)) continue;
                if (create && (c instanceof RigidBodyControl || c instanceof VehicleControl) && field.equals("mass")) continue;
                if (create && (c instanceof GhostControl || c instanceof VehicleControl) && field.equals("halfExtents")) continue;
                edits.add(property(owner,c,field,entry.getValue()));
            }
            if (create) edits.add(new Update(() -> attach(owner,c,slot), () -> detach(owner,c)));
        }
        if (edits.isEmpty()) throw new IllegalArgumentException("Specify a control property");
        return new SceneTools.Change(id(c),List.of(owner),() -> apply(edits),
                () -> edits.reversed().forEach(e -> e.undo.run()),true);
    }

    private static Control create(SceneRequest scene,Spatial owner, Map<String,Object> args) {
        String type = SceneTools.string(args,"type");
        if (type.equals("project")) return ProjectTypes.create(scene.getManager(),SceneTools.string(args,"className"),Control.class);
        if (type.equals("motionPath")) {
            var motion = new MotionEvent();
            motion.setLookAt(Vector3f.UNIT_Z,Vector3f.UNIT_Y);
            motion.setRotation(Quaternion.IDENTITY);
            motion.setPath(path(List.of(List.of(0,0,0),List.of(0,1,0),List.of(1,0,1))));
            return motion;
        }
        if (owner.getControl(PhysicsControl.class) != null)
            throw new IllegalArgumentException("Object already has a physics control; edit or remove it first");
        loadPhysics();
        if (type.equals("ghost") || type.equals("vehicle")) {
            var extents=SceneTools.vector(args.getOrDefault("halfExtents",List.of(1,1,1)));
            if (Math.min(extents.x,Math.min(extents.y,extents.z))<=0) throw new IllegalArgumentException("Expected positive half extents");
            var shape=new BoxCollisionShape(extents);
            return type.equals("ghost") ? new GhostControl(shape) : new VehicleControl(shape,positive(args.getOrDefault("mass",200)));
        }
        if (type.equals("character"))
            return new CharacterControl(new CapsuleCollisionShape(positive(args.getOrDefault("radius",.6f)),
                    number(args.getOrDefault("height",1.8f),0,Float.MAX_VALUE)),
                    number(args.getOrDefault("stepHeight",.03f),0,Float.MAX_VALUE));
        if (!type.equals("rigidBody")) throw new IllegalArgumentException("Unknown control type");
        if (owner.getTriangleCount() == 0) throw new IllegalArgumentException("A mesh is required to generate a collision shape");
        var body = new RigidBodyControl(number(args.getOrDefault("mass",0),0,Float.MAX_VALUE));
        body.setSpatial(owner); // Build the SDK's automatic collision shape before configuring its native parameters.
        return body;
    }

    private static void move(Spatial owner,Control control,int index) {
        int previous=0;
        while (previous<owner.getNumControls() && owner.getControl(previous)!=control) previous++;
        if (previous==owner.getNumControls()) throw new IllegalStateException("Control is no longer attached");
        detach(owner,control);
        try {
            attach(owner,control,index);
        } catch (RuntimeException failure) {
            attach(owner,control,previous);
            throw failure;
        }
    }

    private static void attach(Spatial owner, Control control, int index) {
        owner.addControlAt(Math.min(index,owner.getNumControls()),control);
        try {
            if (control instanceof PhysicsControl p) {
                var preview = SceneApplication.getApplication().getStateManager().getState(BulletAppState.class);
                if (preview != null) p.setPhysicsSpace(preview.getPhysicsSpace());
            }
        } catch (RuntimeException failure) {
            detach(owner,control);
            throw failure;
        }
    }

    private static void detach(Spatial owner,Control control) {
        if (control instanceof PhysicsControl p) p.setPhysicsSpace(null);
        owner.removeControl(control);
    }

    private record Update(Runnable redo,Runnable undo) {}
    private static <T> Update change(Consumer<T> setter,T oldValue,T newValue) {
        return new Update(() -> setter.accept(newValue),() -> setter.accept(oldValue));
    }
    private static void apply(List<Update> edits) {
        int done = 0;
        try {
            for (var edit : edits) { edit.redo.run(); done++; }
        } catch (RuntimeException failure) {
            while (done > 0) edits.get(--done).undo.run();
            throw failure;
        }
    }

    private static Update property(Spatial owner,Control control,String field,Object value) {
        if (field.equals("enabled") && control instanceof PhysicsControl p)
            return change(p::setEnabled,p.isEnabled(),bool(value));
        if (field.equals("enabled") && control instanceof com.jme3.scene.control.AbstractControl c)
            return change(c::setEnabled,c.isEnabled(),bool(value));
        var collision = collisionObject(control);
        if (collision!=null && field.equals("collisionShape")) {
            if (((PhysicsControl)control).getPhysicsSpace()!=null) throw new IllegalStateException("Stop physics before changing the shape");
            var replacement=CollisionShapes.read(owner,value);
            if (replacement.isNonMoving() && collision instanceof com.jme3.bullet.objects.PhysicsRigidBody body && body.getMass()>0 ||
                    control instanceof CharacterControl && !(replacement instanceof com.jme3.bullet.collision.shapes.ConvexShape))
                throw new IllegalArgumentException("Select a movable convex shape for this physics object");
            return change(collision::setCollisionShape,collision.getCollisionShape(),replacement);
        }
        if (collision != null && field.equals("collisionGroup")) {
            int group = integer(value);
            if (Integer.bitCount(group) != 1) throw new IllegalArgumentException("Expected a single collision-group bit");
            return change(collision::setCollisionGroup,collision.getCollisionGroup(),group);
        }
        if (collision != null && field.equals("collideWithGroups"))
            return change(collision::setCollideWithGroups,collision.getCollideWithGroups(),integer(value));
        if (collision!=null && field.equals("boxHalfExtents") && (control instanceof RigidBodyControl ||
                control instanceof GhostControl || control instanceof VehicleControl)) {
            if (((PhysicsControl)control).getPhysicsSpace()!=null) throw new IllegalStateException("Stop physics before changing the shape");
            var extents=SceneTools.vector(value);
            if (Math.min(extents.x,Math.min(extents.y,extents.z))<=0) throw new IllegalArgumentException("Expected positive half extents");
            return change(collision::setCollisionShape,collision.getCollisionShape(),new BoxCollisionShape(extents));
        }
        if (control instanceof VehicleControl vehicle) {
            Update tuning=switch(field) {
                case "frictionSlip" -> change(vehicle::setFrictionSlip,vehicle.getFrictionSlip(),positive(value));
                case "suspensionStiffness" -> change(vehicle::setSuspensionStiffness,vehicle.getSuspensionStiffness(),positive(value));
                case "suspensionCompression" -> change(vehicle::setSuspensionCompression,vehicle.getSuspensionCompression(),positive(value));
                case "suspensionDamping" -> change(vehicle::setSuspensionDamping,vehicle.getSuspensionDamping(),positive(value));
                case "maxSuspensionTravelCm" -> change(vehicle::setMaxSuspensionTravelCm,vehicle.getMaxSuspensionTravelCm(),positive(value));
                case "maxSuspensionForce" -> change(vehicle::setMaxSuspensionForce,vehicle.getMaxSuspensionForce(),positive(value));
                default -> null;
            };
            if (tuning!=null) return tuning;
        }
        if (control instanceof com.jme3.bullet.objects.PhysicsRigidBody b) return switch (field) {
            case "gravity" -> change(b::setGravity,b.getGravity(null),SceneTools.vector(value));
            case "protectGravity" -> change(b::setProtectGravity,b.isGravityProtected(),bool(value));
            case "mass" -> {
                float mass = number(value,0,Float.MAX_VALUE);
                if (mass > 0 && b.getCollisionShape().isNonMoving()) throw new IllegalArgumentException("Dynamic bodies require a movable shape");
                yield change(b::setMass,b.getMass(),mass);
            }
            case "kinematic" -> change(b::setKinematic,b.isKinematic(),bool(value));
            case "friction" -> change(b::setFriction,b.getFriction(),number(value,0,Float.MAX_VALUE));
            case "restitution" -> change(b::setRestitution,b.getRestitution(),number(value,0,1));
            case "linearDamping" -> change(b::setLinearDamping,b.getLinearDamping(),number(value,0,1));
            case "angularDamping" -> change(b::setAngularDamping,b.getAngularDamping(),number(value,0,1));
            default -> throw unsupported(field);
        };
        if (control instanceof CharacterControl c) {
            var body = c.getCharacter();
            return switch (field) {
                case "gravity" -> change(body::setGravity,body.getGravity(null),SceneTools.vector(value));
                case "jumpSpeed" -> change(body::setJumpSpeed,body.getJumpSpeed(),number(value,0,Float.MAX_VALUE));
                case "fallSpeed" -> change(body::setFallSpeed,body.getFallSpeed(),number(value,0,Float.MAX_VALUE));
                case "stepHeight" -> change(body::setStepHeight,body.getStepHeight(),number(value,0,Float.MAX_VALUE));
                case "maxSlope" -> change(body::setMaxSlope,body.getMaxSlope(),number(value,0,(float)Math.PI/2));
                default -> throw unsupported(field);
            };
        }
        if (control instanceof MotionEvent m) return switch (field) {
            case "waypoints" -> change(m::setPath,m.getPath(),path(value));
            case "speed" -> change(m::setSpeed,m.getSpeed(),positive(value));
            default -> throw unsupported(field);
        };
        throw unsupported(field);
    }

    private static com.jme3.bullet.collision.PhysicsCollisionObject collisionObject(Control c) {
        if (c instanceof GhostControl ghost) return ghost;
        if (c instanceof VehicleControl vehicle) return vehicle;
        if (c instanceof RigidBodyControl b) return b;
        if (c instanceof CharacterControl character) return character.getCharacter();
        return null;
    }

    private static List<Float> xyz(Vector3f v) { return List.of(v.x,v.y,v.z); }

    private static int integer(Object value) {
        if (value instanceof Number n && n.doubleValue() == n.intValue()) return n.intValue();
        throw new IllegalArgumentException("Expected a 32-bit integer");
    }

    private static MotionPath path(Object value) {
        if (!(value instanceof List<?> points) || points.size()<2) throw new IllegalArgumentException("Expected at least two waypoints");
        var path = new MotionPath();
        for (Object point : points) path.addWayPoint(SceneTools.vector(point));
        return path;
    }
    private static boolean bool(Object value) {
        if (value instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean");
    }
    private static float positive(Object value) {
        return number(value,Float.MIN_VALUE,Float.MAX_VALUE);
    }
    private static float number(Object value,float min,float max) {
        if (value instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max) return n.floatValue();
        throw new IllegalArgumentException("Expected number in [" + min + ", " + max + "]");
    }
    private static IllegalArgumentException unsupported(String field) {
        return new IllegalArgumentException("Unsupported field for this control: " + field);
    }
}
