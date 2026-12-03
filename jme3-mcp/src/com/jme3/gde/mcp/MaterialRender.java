package com.jme3.gde.mcp;

import com.jme3.gde.materials.MaterialPreviewControls;
import com.jme3.material.RenderState;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;

final class MaterialRender {
    static final Map<String,Object> FLAG = Map.of("type","boolean");
    static final List<String> SHAPES = List.of("Sphere","Box","Quad","Teapot");
    static final Map<String,Object> STATES = Map.of(
            "Wireframe",FLAG,"DepthWrite",FLAG,"DepthTest",FLAG,"ColorWrite",FLAG,
            "FaceCull",choices(RenderState.FaceCullMode.values()), "Blend",choices(RenderState.BlendMode.values()),
            "PolyOffset",Map.of("type","array","items",Map.of("type","number"),"minItems",2,"maxItems",2));

    private static Map<String,Object> choices(Enum<?>[] values) {
        return Map.of("enum", Arrays.stream(values).map(Enum::name).toList());
    }

    static Map<String,Object> describe(RenderState state) {
        return Map.of("Wireframe",state.isWireframe(),"DepthWrite",state.isDepthWrite(),"DepthTest",state.isDepthTest(),
                "ColorWrite",state.isColorWrite(),"FaceCull",state.getFaceCullMode().name(),"Blend",state.getBlendMode().name(),
                "PolyOffset",List.of(state.getPolyOffsetFactor(),state.getPolyOffsetUnits()));
    }

    static Object edit(String operation,Map<String,Object> args) throws Exception {
        if(args.isEmpty()) throw new IllegalArgumentException("Specify at least one render state");
        var doc = SceneTools.onEdt(MaterialInspector::snapshot);
        var before = MaterialInspector.load(doc,doc.text(),null);
        String text = doc.text();
        for(var entry : args.entrySet()) {
            String name = entry.getKey();
            Object value = entry.getValue();
            String literal = switch(name) {
                case "Wireframe","DepthWrite","DepthTest","ColorWrite" -> {
                    if(!(value instanceof Boolean flag)) throw new IllegalArgumentException("Expected boolean for "+name);
                    yield flag ? "On" : "Off";
                }
                case "FaceCull" -> RenderState.FaceCullMode.valueOf(String.valueOf(value)).name();
                case "Blend" -> RenderState.BlendMode.valueOf(String.valueOf(value)).name();
                case "PolyOffset" -> {
                    if(!(value instanceof List<?> pair) || pair.size()!=2) throw new IllegalArgumentException("Expected [factor, units]");
                    yield finite(pair.get(0))+" "+finite(pair.get(1));
                }
                default -> throw new IllegalArgumentException("Unknown render state "+name);
            };
            text = replace(text,name,literal);
        }
        return MaterialInspector.apply(doc,before,text,Map.of("asset",doc.path(),"updated",args));
    }

    private static float finite(Object value) {
        if(value instanceof Number number && Float.isFinite(number.floatValue())) return number.floatValue();
        throw new IllegalArgumentException("Expected finite polygon offset");
    }

    private static String replace(String text,String name,String value) {
        String code = Pattern.compile("//[^\\r\\n]*").matcher(text).replaceAll(m -> " ".repeat(m.group().length()));
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        var block = Pattern.compile("(?<=[{;\\n}])\\s*AdditionalRenderState\\s*\\{").matcher(code);
        if(!block.find()){
            int end = code.lastIndexOf('}');
            return text.substring(0,end)+nl+"    AdditionalRenderState {"+nl+"        "+name+" "+value+nl+"    }"+nl+text.substring(end);
        }
        int start = block.end(), end = code.indexOf('}',start);
        if(end < 0 || block.find()) throw new IllegalArgumentException("Ambiguous AdditionalRenderState block");
        var entry = Pattern.compile("(?:^|[;\\n])[ \\t]*"+name+"[ \\t]+([^;\\r\\n]*?\\S)(?=[ \\t]*(?:[;\\r\\n]|$))")
                .matcher(code.substring(start,end));
        if(!entry.find()) return text.substring(0,end)+nl+"        "+name+" "+value+nl+text.substring(end);
        int from = start+entry.start(1), to = start+entry.end(1);
        if(entry.find()) throw new IllegalArgumentException("Duplicate render state "+name);
        return text.substring(0,from)+value+text.substring(to);
    }

    static Object preview(String name,Map<String,Object> args) throws Exception {
        if(name.equals("capture_material_preview")){
            var frame = SceneTools.onEdt(() -> MaterialInspector.snapshot().editor().getLookup().lookup(MaterialPreviewControls.class).previewFrame());
            var image = frame.get(15,TimeUnit.SECONDS);
            var output = new ByteArrayOutputStream();
            ImageIO.write(image,"png",output);
            return new ImageContent(null,Base64.getEncoder().encodeToString(output.toByteArray()),"image/png",null);
        }
        String shape = (String)args.get("shape");
        if(shape != null && !SHAPES.contains(shape)) throw new IllegalArgumentException("Unknown preview shape");
        Boolean pbr = (Boolean)args.get("pbr"), animation = (Boolean)args.get("animation");
        return SceneTools.onEdt(() -> MaterialInspector.snapshot().editor().getLookup().lookup(MaterialPreviewControls.class).configurePreview(shape,pbr,animation));
    }
}
