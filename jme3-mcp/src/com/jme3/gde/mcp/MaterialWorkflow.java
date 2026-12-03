package com.jme3.gde.mcp;

import com.jme3.gde.materials.MaterialEditingSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Revision-checked edits against the active native document. */
final class MaterialWorkflow {
    static MaterialEditingSession session(MaterialInspector.Snapshot doc) {
        return doc.editor().getLookup().lookup(MaterialEditingSession.class);
    }

    static void check(MaterialInspector.Snapshot doc, String expected) {
        if (!session(doc).revision().equals(expected))
            throw new IllegalStateException("Material revision changed. Read the active document again.");
    }

    private static Map<String,Object> state(MaterialInspector.Snapshot doc) {
        var session = session(doc);
        var history = doc.editor().getUndoRedo();
        return Map.of("asset",doc.path(),"project",doc.manager().getAssetFolder().getPath(),"revision",session.revision(),
                "modified",doc.modified(),"view",session.view(),"saveImmediate",session.immediate(),
                "canUndo",history.canUndo(),"canRedo",history.canRedo());
    }

    static Object controls(String operation, Map<String,Object> args) throws Exception {
        return SceneTools.onEdt(() -> {
            var doc = MaterialInspector.snapshot();
            if (operation.equals("get_material_source")) {
                var response = new LinkedHashMap<>(state(doc));
                response.put("text",doc.text());
                return response;
            }
            if (operation.equals("get_material_history")) return state(doc);
            check(doc,SceneTools.string(args,"revision"));
            var history = doc.editor().getUndoRedo();
            switch (operation) {
                case "undo_material" -> {
                    if (!history.canUndo()) throw new IllegalStateException("No material edit to undo");
                    history.undo();
                }
                case "redo_material" -> {
                    if (!history.canRedo()) throw new IllegalStateException("No material edit to redo");
                    history.redo();
                }
                case "set_material_editor_options" -> {
                    String view = (String)args.get("view");
                    if (view != null && !List.of("design","source").contains(view))
                        throw new IllegalArgumentException("Expected design or source");
                    session(doc).configure(view,(Boolean)args.get("saveImmediate"));
                }
                default -> throw new IllegalArgumentException("Unknown material action");
            }
            return state(MaterialInspector.snapshot());
        });
    }

    static Object edit(String operation, Map<String,Object> args) throws Exception {
        String revision = SceneTools.string(args,"revision");
        var doc = SceneTools.onEdt(() -> {
            var current = MaterialInspector.snapshot();
            check(current,revision);
            return current;
        });
        String text = operation.equals("replace_material_source") ? SceneTools.string(args,"text") : doc.text();
        if (operation.equals("material_batch")) {
            if (!(args.get("edits") instanceof List<?> edits) || edits.isEmpty() || edits.size() > 128)
                throw new IllegalArgumentException("Expected 1 to 128 ordered text replacements");
            for (int i=0; i<edits.size(); i++) {
                if (!(edits.get(i) instanceof Map<?,?> entry) || entry.size()!=2 ||
                        !(entry.get("find") instanceof String find) || find.isEmpty() ||
                        !(entry.get("replace") instanceof String replacement))
                    throw new IllegalArgumentException("Invalid edit "+(i+1));
                int start=text.indexOf(find);
                if (start<0 || text.indexOf(find,start+1)>=0)
                    throw new IllegalArgumentException("Edit "+(i+1)+" requires exactly one match");
                text=text.substring(0,start)+replacement+text.substring(start+find.length());
            }
        }
        // The engine's block parser also accepts an unterminated root at EOF.
        // Leave incomplete text readable in the editor, but never publish it as a validated edit.
        String code=text.replaceAll("//[^\\r\\n]*","");
        int depth=0, end=-1;
        for(int i=0;i<code.length();i++){
            char token=code.charAt(i);
            if(token=='{') depth++;
            else if(token=='}' && --depth==0){ end=i; break; }
            if(depth<0) break;
        }
        if(end<0 || !code.substring(end+1).isBlank())
            throw new IllegalArgumentException("Expected one complete material block");
        var parsed = new MaterialSource(text);
        MaterialDocuments.definition(doc.manager(),text.substring(parsed.definition.start(),parsed.definition.end()));
        var after = MaterialInspector.load(doc,text,null);
        for (String name : parsed.overrides.keySet())
            if (after.getMaterialDef().getMaterialParam(name)==null) throw new IllegalArgumentException("Unknown parameter "+name);
        String replacement = text;
        return SceneTools.onEdt(() -> {
            var current = MaterialInspector.snapshot();
            check(current,revision);
            current.editor().getLookup().lookup(com.jme3.gde.materials.MaterialDocumentEdit.class)
                    .replace(doc.text(),replacement,null,after);
            return state(MaterialInspector.snapshot());
        });
    }
}
