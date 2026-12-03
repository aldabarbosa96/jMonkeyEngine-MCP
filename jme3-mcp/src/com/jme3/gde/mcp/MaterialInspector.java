package com.jme3.gde.mcp;

import com.jme3.asset.AssetInfo;
import com.jme3.asset.AssetKey;
import com.jme3.asset.MaterialKey;
import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.materials.JMEMaterialDataObject;
import com.jme3.gde.materials.MaterialDocumentEdit;
import com.jme3.gde.materials.multiview.MaterialEditorTopComponent;
import com.jme3.material.Material;
import com.jme3.material.plugins.J3MLoader;
import java.awt.EventQueue;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.regex.Pattern;
import com.jme3.util.blockparser.BlockLanguageParser;
import java.util.TreeMap;
import java.util.concurrent.FutureTask;
import javax.swing.text.Document;
import org.openide.windows.TopComponent;

final class MaterialInspector {
    record Snapshot(TopComponent editor, String path, String text, ProjectAssetManager manager, boolean modified, String source) {}

    static Object inspect() throws Exception {
        var task = new FutureTask<>(MaterialInspector::snapshot);
        EventQueue.invokeLater(task);
        Snapshot doc = task.get();
        Material material = load(doc, doc.text(), null);
        var source = new MaterialSource(doc.text());
        var parameters = new TreeMap<String, Map<String, Object>>();
        for (var definition : material.getMaterialDef().getMaterialParams()) {
            var value = material.getParam(definition.getName());
            var entry = new LinkedHashMap<String, Object>();
            entry.put("type", definition.getVarType().name());
            entry.put("explicit", source.overrides.containsKey(definition.getName()));
            entry.put("default", definition.getValue() == null ? null : definition.getValueAsString());
            entry.put("value", value == null ? null : value.getValueAsString());
            if(value!=null && value.getValue() instanceof com.jme3.texture.Texture texture)
                entry.put("texture",MaterialMaps.describe(texture,doc));
            parameters.put(definition.getName(), entry);
        }
        return Map.of("asset", doc.path(), "name", material.getName(), "definition",
                material.getMaterialDef().getAssetName(), "modified", doc.modified(),
                "source", doc.source(), "parameters", parameters, "renderState", MaterialRender.describe(material.getAdditionalRenderState()));
    }

    static Object setColor(Map<String, Object> args) throws Exception {
        if (!(args.get("parameter") instanceof String name) || !name.matches("[A-Za-z_][A-Za-z_0-9]*"))
            throw new IllegalArgumentException("Expected a material parameter name");
        if (!(args.get("rgba") instanceof List<?> components) || components.size() != 4)
            throw new IllegalArgumentException("Expected four RGBA components");
        var values = new java.util.StringJoiner(" ");
        for (Object component : components) {
            if (!(component instanceof Number n) || !(n.doubleValue() >= 0 && n.doubleValue() <= 1))
                throw new IllegalArgumentException("RGBA components must be numbers from 0 to 1");
            values.add(Float.toString(n.floatValue()));
        }
        return setParameter(name, components, values.toString());
    }

    static Object setScalar(Map<String,Object> args) throws Exception {
        if (!(args.get("parameter") instanceof String name) || !name.matches("[A-Za-z_][A-Za-z_0-9]*"))
            throw new IllegalArgumentException("Expected a material parameter name");
        return setParameter(name, args.get("value"), null);
    }

    private static String scalarLiteral(Material material, String name, Object value) {
        var definition = material.getMaterialDef().getMaterialParam(name);
        if (definition == null) throw new IllegalArgumentException("Unknown material parameter: " + name);
        switch (definition.getVarType()) {
            case Boolean -> {
                if (value instanceof Boolean flag) return flag.toString();
            }
            case Float -> {
                if (value instanceof Number n && Float.isFinite(n.floatValue())) return Float.toString(n.floatValue());
            }
            case Int -> {
                if (value instanceof Number n) {
                    try {
                        return Integer.toString(new java.math.BigDecimal(n.toString()).intValueExact());
                    } catch (ArithmeticException | NumberFormatException invalid) {
                        throw new IllegalArgumentException("Expected a signed 32-bit integer");
                    }
                }
            }
            default -> throw new IllegalArgumentException("Expected a Boolean, Float or Int material parameter: " + name);
        }
        throw new IllegalArgumentException("Invalid value for " + definition.getVarType() + " parameter " + name);
    }

    private static Object setParameter(String name, Object value, String colorLiteral) throws Exception {
        var read = new FutureTask<>(MaterialInspector::snapshot);
        EventQueue.invokeLater(read);
        var doc = read.get();
        Material before = load(doc, doc.text(), colorLiteral == null ? null : name);
        String literal = colorLiteral == null ? scalarLiteral(before, name, value) : colorLiteral;
        String text = replaceParameter(doc.text(), name, literal);
        return apply(doc,before,text,Map.of("asset", doc.path(), "parameter", name, colorLiteral == null ? "value" : "rgba", value));
    }

    static Object setMapOrVector(String operation,Map<String,Object> args) throws Exception {
        var doc=SceneTools.onEdt(MaterialInspector::snapshot);
        String name=SceneTools.string(args,"parameter");
        boolean vector=operation.equals("set_material_vector");
        var before=load(doc,doc.text(),vector?name:null,"Vector[234]");
        var parameter=before.getMaterialDef().getMaterialParam(name);
        if(parameter==null)throw new IllegalArgumentException("Unknown material parameter: "+name);
        String literal=vector?MaterialMaps.vector(parameter.getVarType(),args.get("value"))
                :MaterialMaps.texture(doc,parameter.getVarType(),args);
        return apply(doc,before,replaceParameter(doc.text(),name,literal),Map.of("asset",doc.path(),"parameter",name,"literal",literal));
    }

    static Object editDocument(String operation,Map<String,Object> args) throws Exception {
        var doc=SceneTools.onEdt(MaterialInspector::snapshot);
        var before=load(doc,doc.text(),null);
        var source=new MaterialSource(doc.text());
        String text=doc.text();
        var result=new LinkedHashMap<String,Object>();
        result.put("asset",doc.path());
        switch(operation){
            case "rename_material" -> text=source.name.replace(text,MaterialSource.name(SceneTools.string(args,"name")));
            case "reset_material_parameter" -> {
                String name=SceneTools.string(args,"parameter");
                if(before.getMaterialDef().getMaterialParam(name)==null)throw new IllegalArgumentException("Unknown material parameter: "+name);
                var range=source.overrides.get(name);
                if(range!=null)text=range.replace(text,"");
            }
            case "change_material_definition" -> {
                String target=MaterialDocuments.definition(doc.manager(),SceneTools.string(args,"definition"));
                Material empty=load(doc,"Material Probe : "+target+" {\n}\n",null);
                var incompatible=new java.util.ArrayList<String>();
                for(String name:source.overrides.keySet()){
                    var old=before.getMaterialDef().getMaterialParam(name);
                    var next=empty.getMaterialDef().getMaterialParam(name);
                    if(next==null || old==null || next.getVarType()!=old.getVarType())incompatible.add(name);
                }
                Object policy=args.getOrDefault("onIncompatible","cancel");
                if(!List.of("cancel","drop").contains(policy))throw new IllegalArgumentException("Invalid onIncompatible");
                if(!incompatible.isEmpty() && !"drop".equals(policy))throw new IllegalArgumentException("Incompatible overrides: "+incompatible);
                for(String name:incompatible.reversed())text=source.overrides.get(name).replace(text,"");
                text=source.definition.replace(text,target);
                result.put("removed",incompatible);
            }
            default -> throw new IllegalArgumentException("Unknown material operation");
        }
        return apply(doc,before,text,result);
    }

    static Object apply(Snapshot doc,Material before,String text,Map<String,Object> result) throws Exception {
        Material after = load(doc, text, null);
        var apply = new FutureTask<>(() -> {
            if (TopComponent.getRegistry().getActivated() != doc.editor())
                throw new IllegalStateException("The active material changed");
            var edit = doc.editor().getLookup().lookup(MaterialDocumentEdit.class);
            if (edit == null) throw new IllegalStateException("Install the matching Material Editor module");
            edit.replace(doc.text(), text, before, after);
            return result;
        });
        EventQueue.invokeLater(apply);
        return apply.get();
    }

    // Work on offsets in the original document. Keep comments, whitespace and unrelated edits.
    private static String replaceParameter(String source, String name, String value) {
        String code = Pattern.compile("//[^\\r\\n]*").matcher(source)
                .replaceAll(m -> " ".repeat(m.group().length()));
        var block = Pattern.compile("(?<=[{;\\n}])\\s*MaterialParameters\\s*\\{").matcher(code);
        if (!block.find()) {
            int end = code.lastIndexOf('}');
            return source.substring(0, end) + "\n    MaterialParameters {\n        " + name + " : "
                    + value + "\n    }\n" + source.substring(end);
        }
        int start = block.end();
        int end = code.indexOf('}', start);
        if (end < 0 || block.find()) throw new IllegalArgumentException("Ambiguous MaterialParameters block");
        var param = Pattern.compile("(?:^|[;\\n])\\s*" + Pattern.quote(name)
                + "[ \\t]*:[ \\t]*([^;\\r\\n]*?\\S)(?=[ \\t]*(?:[;\\r\\n]|$))")
                .matcher(code.substring(start, end));
        if (!param.find()) return source.substring(0, end) + "\n        " + name + " : " + value + "\n" + source.substring(end);
        int from = start + param.start(1), to = start + param.end(1);
        if (param.find()) throw new IllegalArgumentException("Duplicate material parameter: " + name);
        return source.substring(0, from) + value + source.substring(to);
    }

    static Material load(Snapshot doc,String text,String parameter) throws Exception {
        return load(doc,text,parameter,"Color");
    }

    private static Material load(Snapshot doc, String text, String parameter, String declaredType) throws Exception {
        var info = new AssetInfo(doc.manager(), new MaterialKey(doc.path())) {
            @Override public InputStream openStream() {
                return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
            }
        };
        // jME's classpath locator resolves built-in MatDefs through the thread
        // context loader. HTTP workers normally inherit the servlet loader.
        Thread worker = Thread.currentThread();
        ClassLoader original = worker.getContextClassLoader();
        Material material;
        try {
            worker.setContextClassLoader(org.openide.util.Lookup.getDefault().lookup(ClassLoader.class));
            if (!(new J3MLoader().load(info) instanceof Material instance)) {
                throw new IllegalArgumentException("Expected a .j3m material");
            }
            material = instance;
            if (parameter != null) {
                var def = doc.manager().locateAsset(new AssetKey<>(material.getMaterialDef().getAssetName()));
                if (def == null) throw new IllegalArgumentException("Material definition unavailable");
                try (var stream = def.openStream()) {
                    boolean matches = BlockLanguageParser.parse(stream).stream()
                            .flatMap(root -> root.getContents().stream())
                            .filter(section -> section.getLine().equals("MaterialParameters"))
                            .flatMap(section -> section.getContents().stream())
                            .anyMatch(p -> p.getLine().matches(declaredType+"\\s+" + Pattern.quote(parameter) + "(?:\\s.*|:.*|$)"));
                    if (!matches) throw new IllegalArgumentException("Expected a declared "+declaredType+" parameter: "+parameter);
                }
            }
        } finally {
            worker.setContextClassLoader(original);
        }
        return material;
    }

    static Snapshot snapshot() throws Exception {
        TopComponent editor = TopComponent.getRegistry().getActivated();
        if (!(editor instanceof MaterialEditorTopComponent)) {
            throw new IllegalStateException("Activate a .j3m document in Material Editor");
        }
        var file = editor.getLookup().lookup(JMEMaterialDataObject.class);
        if (file == null) throw new IllegalStateException("Material document unavailable");
        var manager = file.getLookup().lookup(ProjectAssetManager.class);
        if (manager == null) throw new IllegalStateException("Material has no project asset manager");
        String path = manager.getRelativeAssetPath(file.getPrimaryFile().getPath());
        var buffer = editor.getLookup().lookup(Document.class);
        if (buffer != null) {
            return new Snapshot(editor, path, buffer.getText(0, buffer.getLength()), manager,
                    file.isModified(), "editor");
        }
        // Stock SDK builds do not publish their text buffer.
        if (file.isModified()) throw new IllegalStateException("Save this material or use the updated Material Editor");
        return new Snapshot(editor, path, file.getPrimaryFile().asText(), manager, false, "savedFile");
    }
}
