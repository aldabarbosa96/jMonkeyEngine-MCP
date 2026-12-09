package com.jme3.gde.mcp;

import com.jme3.gde.core.assets.ProjectAssetManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ProjectManager;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.filesystems.*;

final class ProjectDocuments {
    static Map<String,Object> resolve(String tool, Map<String,Object> args) throws Exception {
        if (args.containsKey("asset") || args.containsKey("project")) throw new IllegalArgumentException("Use path or project/asset");
        Path path = Path.of(SceneTools.string(args, "path"));
        if (!path.isAbsolute()) throw new IllegalArgumentException("Expected an absolute project asset path");
        path = path.toRealPath();
        FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
        if (file == null || !file.isData() || !file.hasExt(tool.equals("open_material") ? "j3m" : "j3o"))
            throw new IllegalArgumentException("Expected an existing project asset with the correct extension");
        var projects = ProjectManager.getDefault();
        for (var dir = file.getParent(); dir != null; dir = dir.getParent()) {
            if (!projects.isProject(dir)) continue;
            Project project = projects.findProject(dir);
            var assets = project == null ? null : project.getLookup().lookup(ProjectAssetManager.class);
            if (assets == null || assets.getAssetFolder() == null) continue;
            var relative = FileUtil.getRelativePath(assets.getAssetFolder(), file);
            if (relative == null) continue;
            var opened = OpenProjects.getDefault();
            opened.open(new Project[]{project}, false);
            if (!Arrays.asList(opened.openProjects().get(45, TimeUnit.SECONDS)).contains(project))
                throw new IOException("SDK could not open project " + dir.getPath());
            var resolved = new HashMap<>(args);
            resolved.remove("path");
            resolved.put("project", assets.getAssetFolder().getPath());
            resolved.put("asset", relative);
            return resolved;
        }
        throw new IllegalArgumentException("File must be inside the assets of a recognized jMonkeyEngine SDK project");
    }
}

