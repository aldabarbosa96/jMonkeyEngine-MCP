package com.jme3.gde.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Source ranges for the editable parts of a J3M. All offsets refer to the unmodified buffer. */
final class MaterialSource {
    private static final Pattern HEADER = Pattern.compile("^\\s*Material\\s+([^:{};]*?)[ \\t]*:\\s*([^{};]*?)[ \\t\\r\\n]*\\{");
    private static final Pattern BLOCK = Pattern.compile("(?<=[{;\\n}])\\s*MaterialParameters\\s*\\{");
    private static final Pattern ENTRY = Pattern.compile("(?:^|[;\\n])[ \\t]*([A-Za-z_][A-Za-z_0-9]*)[ \\t]*:[ \\t]*([^;\\r\\n]+?)(?=[ \\t]*(?:[;\\r\\n]|$))");
    record Range(int start,int end) {
        String replace(String text,String value){return text.substring(0,start)+value+text.substring(end);}
    }
    final Range name,definition;
    final Map<String,Range> overrides = new LinkedHashMap<>();

    MaterialSource(String text) {
        String masked=Pattern.compile("//[^\\r\\n]*").matcher(text).replaceAll(m->" ".repeat(m.group().length()));
        var header=HEADER.matcher(masked);
        if(!header.find()) throw new IllegalArgumentException("Expected a Material header");
        name=new Range(header.start(1),header.end(1));
        definition=new Range(header.start(2),header.end(2));
        var block=BLOCK.matcher(masked);
        if(!block.find()) return;
        int offset=block.end(), end=masked.indexOf('}',offset);
        if(end<0 || block.find())throw new IllegalArgumentException("Ambiguous MaterialParameters block");
        var entry=ENTRY.matcher(masked.substring(offset,end));
        while(entry.find()){
            String key=entry.group(1);
            if(overrides.put(key,new Range(offset+entry.start(1),offset+entry.end(2)))!=null)
                throw new IllegalArgumentException("Duplicate material parameter: "+key);
        }
    }

    static String name(String value){
        if(value.isBlank() || !value.equals(value.strip()) || value.matches("(?s).*[\\p{Cntrl}:{};].*") || value.contains("//"))
            throw new IllegalArgumentException("Invalid material name");
        return value;
    }
}
