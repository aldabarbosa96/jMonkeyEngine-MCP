package com.jme3.gde.mcp;

import com.jme3.gde.core.assets.ProjectAssetManager;
import com.jme3.gde.materials.JMEMaterialDataObject;
import com.jme3.gde.materials.multiview.MaterialEditorTopComponent;
import java.nio.file.*;
import java.util.*;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.cookies.SaveCookie;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.windows.TopComponent;

final class MaterialDocuments {
    private static TopComponent active(){
        if(TopComponent.getRegistry().getActivated() instanceof MaterialEditorTopComponent editor)return editor;
        throw new IllegalStateException("Activate a Material Editor document");
    }
    private static JMEMaterialDataObject data(TopComponent editor){
        return editor.getLookup().lookup(JMEMaterialDataObject.class);
    }
    private static ProjectAssetManager owner(TopComponent editor){
        return data(editor).getLookup().lookup(ProjectAssetManager.class);
    }
    private static Map<String,Object> row(TopComponent editor){
        var m=owner(editor);
        return Map.of("project",m.getAssetFolder().getPath(),"asset",m.getRelativeAssetPath(data(editor).getPrimaryFile().getPath()),
                "modified",data(editor).isModified(),"active",TopComponent.getRegistry().getActivated()==editor);
    }
    private static Map<String,ProjectAssetManager> projects(){
        var projects=new TreeMap<String,ProjectAssetManager>();
        for(var project:OpenProjects.getDefault().getOpenProjects()){
            var m=project.getLookup().lookup(ProjectAssetManager.class);
            if(m!=null && m.getAssetFolder()!=null)projects.put(m.getAssetFolder().getPath(),m);
        }
        for(var editor:TopComponent.getRegistry().getOpened())if(editor instanceof MaterialEditorTopComponent && owner(editor)!=null){
            var m=owner(editor);
            projects.put(m.getAssetFolder().getPath(),m);
        }
        return projects;
    }
    static void relative(String key,String extension){
        if(!key.toLowerCase(Locale.ROOT).endsWith(extension) || key.matches("(?s).*[\\\\:{};\\p{Cntrl}].*") ||
                Arrays.stream(key.split("/",-1)).anyMatch(s->s.isBlank() || s.equals(".") || s.equals("..")))
            throw new IllegalArgumentException("Expected a relative "+extension+" asset key");
    }
    static String definition(ProjectAssetManager manager,String key) throws Exception {
        relative(key,".j3md");
        Path root=FileUtil.toFile(manager.getAssetFolder()).toPath().toRealPath();
        Path local=root.resolve(key);
        if(Files.exists(local) && !local.toRealPath().startsWith(root))throw new IllegalArgumentException("Definition outside project");
        return key;
    }
    private static Path file(ProjectAssetManager manager,String key) throws Exception {
        relative(key,".j3m");
        Path root=FileUtil.toFile(manager.getAssetFolder()).toPath().toRealPath();
        Path path=root.resolve(key);
        if(!path.getParent().toRealPath().startsWith(root) || Files.isSymbolicLink(path))
            throw new IllegalArgumentException("Choose an existing folder inside the project");
        return path;
    }
    private static void save(TopComponent editor) throws Exception {
        if(!data(editor).isModified())return;
        var cookie=data(editor).getLookup().lookup(SaveCookie.class);
        if(cookie==null)throw new IllegalStateException("Material is not writable");
        cookie.save();
    }

    synchronized Object call(String name,Map<String,Object> args) throws Exception {
        var managers=SceneTools.onEdt(MaterialDocuments::projects);
        if(name.equals("list_material_documents")){
            var rows=new ArrayList<Object>();
            for(var e:managers.entrySet()){
                rows.add(Map.of("project",e.getKey(),"materials",Arrays.asList(e.getValue().getMaterials(false)),
                        "definitions",Arrays.asList(e.getValue().getMatDefs())));
            }
            return Map.of("projects",rows,"opened",SceneTools.onEdt(()->TopComponent.getRegistry().getOpened().stream()
                    .filter(t->t instanceof MaterialEditorTopComponent && owner(t)!=null).map(MaterialDocuments::row).toList()));
        }
        if(name.equals("save_material") || name.equals("close_material"))return SceneTools.onEdt(()->{
            var editor=active();
            if(args.containsKey("revision"))MaterialWorkflow.check(MaterialInspector.snapshot(),SceneTools.string(args,"revision"));
            var info=row(editor);
            if(name.equals("save_material")){save(editor);return row(editor);}
            Object policy=args.getOrDefault("onModified","cancel");
            if(!List.of("save","cancel","discard").contains(policy))throw new IllegalArgumentException("Invalid onModified");
            boolean dirty=data(editor).isModified();
            if(dirty && policy.equals("cancel"))throw new IllegalStateException("Material has unsaved changes");
            if(policy.equals("save"))save(editor);
            boolean discard=dirty && policy.equals("discard");
            if(discard)data(editor).setModified(false);
            try{
                if(!editor.close())throw new IllegalStateException("Editor refused to close");
            }finally{if(discard && editor.isOpened())data(editor).setModified(true);}
            return Map.of("closed",info.get("asset"));
        });
        boolean copy=name.equals("save_material_as");
        var snapshot=copy?SceneTools.onEdt(MaterialInspector::snapshot):null;
        var manager=args.containsKey("project")?managers.get(SceneTools.string(args,"project")):SceneTools.onEdt(()->owner(active()));
        if(manager==null || copy && manager!=snapshot.manager())throw new IllegalArgumentException("Choose a valid material project");
        String asset=SceneTools.string(args,"asset");
        Path dest=file(manager,asset);
        if(name.equals("open_material"))return open(dest,manager);
        if(Files.exists(dest,LinkOption.NOFOLLOW_LINKS))throw new FileAlreadyExistsException(asset);
        String content;
        if(copy)content=snapshot.text();
        else{
            String def=definition(manager,SceneTools.string(args,"definition"));
            String title=MaterialSource.name((String)args.getOrDefault("name",dest.getFileName().toString().replaceFirst("(?i)\\.j3m$","")));
            content="Material "+title+" : "+def+" {\n    MaterialParameters {\n    }\n}\n";
        }
        MaterialInspector.load(new MaterialInspector.Snapshot(null,asset,content,manager,false,"new"),content,null);
        Path stage=Files.createTempFile(dest.getParent(),".material-",".tmp");
        try{
            Files.writeString(stage,content);
            return SceneTools.onEdt(()->{
                if(copy){
                    var current=MaterialInspector.snapshot();
                    if(args.containsKey("revision"))MaterialWorkflow.check(current,SceneTools.string(args,"revision"));
                    if(current.editor()!=snapshot.editor() || !current.text().equals(content))throw new IllegalStateException("Material changed during save as");
                }
                Files.move(stage,dest);
                return open(dest,manager);
            });
        }finally{Files.deleteIfExists(stage);}
    }
    private static Object open(Path dest,ProjectAssetManager manager) throws Exception {
        if(!Files.isRegularFile(dest))throw new NoSuchFileException(dest.toString());
        FileUtil.refreshFor(dest.toFile());
        var file=FileUtil.toFileObject(FileUtil.normalizeFile(dest.toFile()));
        if(!(DataObject.find(file) instanceof JMEMaterialDataObject object))throw new IllegalArgumentException("Expected SDK material");
        return SceneTools.onEdt(()->{
            for(var existing:TopComponent.getRegistry().getOpened()){
                if(existing instanceof MaterialEditorTopComponent && data(existing)==object){existing.requestActive();return row(existing);}
            }
            var owner=object.getLookup().lookup(ProjectAssetManager.class);
            if(owner!=null && owner!=manager)throw new IllegalArgumentException("Material belongs to another project");
            if(owner==null)object.getLookupContents().add(manager);
            var support=object.getLookup().lookup(com.jme3.gde.materials.multiview.MaterialOpenSupport.class);
            if(support==null)support=new com.jme3.gde.materials.multiview.MaterialOpenSupport(object.getPrimaryEntry());
            support.open();
            for(var editor:TopComponent.getRegistry().getOpened()){
                if(editor instanceof MaterialEditorTopComponent && data(editor)==object){editor.requestActive();return row(editor);}
            }
            throw new IllegalStateException("Material editor did not open");
        });
    }
}
