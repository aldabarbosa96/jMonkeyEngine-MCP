package com.jme3.gde.mcp;

import com.jme3.export.binary.BinaryExporter;
import com.jme3.export.binary.BinaryImporter;
import com.jme3.gde.core.scene.SceneRequest;
import com.jme3.scene.*;
import java.io.*;
import java.util.*;

final class SceneBatch {
    // Render-thread snapshots; importing resolves external assets in the destination project.
    private List<byte[]> clipboard = List.of();
    void copy(List<Spatial> objects) {
        var next = new ArrayList<byte[]>();
        for (var object : objects) {
            var out = new ByteArrayOutputStream();
            try { BinaryExporter.getInstance().save(object,out); }
            catch (IOException e) { throw new UncheckedIOException(e); }
            next.add(out.toByteArray());
        }
        clipboard = List.copyOf(next);
    }
    private record Slot(Spatial item,Node parent,int index) {
        void restore() { parent.attachChildAt(item,Math.min(index,parent.getQuantity())); }
    }
    SceneTools.Change edit(String action,SceneRequest scene,List<Spatial> targets,Node destination,Integer index,
            java.util.function.Function<Spatial,String> id) {
        List<Slot> slots = targets.stream().map(s -> new Slot(s,s.getParent(),s.getParent().getChildIndex(s)))
                .sorted(Comparator.comparingInt(Slot::index)).toList();
        var affected = new LinkedHashSet<Spatial>();
        slots.forEach(s -> affected.add(s.parent));
        if (destination!=null) affected.add(destination);
        var inserted = new ArrayList<Spatial>();
        switch (action) {
            case "paste" -> {
                if (clipboard.isEmpty()) throw new IllegalStateException("Scene clipboard is empty");
                for (byte[] bytes : clipboard) {
                    var importer = new BinaryImporter();
                    importer.setAssetManager(scene.getManager());
                    try { inserted.add((Spatial)importer.load(bytes)); }
                    catch (IOException e) { throw new UncheckedIOException(e); }
                }
            }
            case "duplicate" -> {
                for (Spatial s : targets) {
                    Spatial clone = s.clone();
                    clone.move(1,0,1);
                    inserted.add(clone);
                }
            }
            case "move" -> {
                for (var s : targets) if (s==destination || (s instanceof Node n && destination.hasAncestor(n)))
                    throw new IllegalArgumentException("Move would create a cycle");
                inserted.addAll(targets);
            }
            case "cut","delete" -> {}
            default -> throw new IllegalArgumentException("Unknown batch action");
        }
        boolean detach = Set.of("cut","move","delete").contains(action);
        int start = destination==null ? 0 : destination.getQuantity();
        if (action.equals("move")) start -= (int)targets.stream().filter(s -> s.getParent()==destination).count();
        if (index!=null && (index<0 || index>start)) throw new IllegalArgumentException("Invalid final sibling index");
        final int offset = index==null ? start : index;
        if (action.equals("cut")) copy(targets);
        Runnable redo = () -> {
            if (detach) targets.forEach(Spatial::removeFromParent);
            for (int i=0;i<inserted.size();i++) {
                if (destination==null) targets.get(i).getParent().attachChild(inserted.get(i));
                else destination.attachChildAt(inserted.get(i),Math.min(destination.getQuantity(),offset+i));
            }
        };
        Runnable undo = () -> {
            inserted.forEach(Spatial::removeFromParent);
            if (detach) slots.forEach(Slot::restore);
        };
        var changed=inserted.isEmpty()?targets:inserted;
        return new SceneTools.Change(action,List.copyOf(affected),redo,undo,false,null,null,
                Map.of("action",action,"ids",changed.stream().map(id).toList()));
    }
}
