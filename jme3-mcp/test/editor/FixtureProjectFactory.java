package qa;

import com.jme3.gde.core.assets.ProjectAssetManager;
import org.netbeans.api.project.Project;
import org.netbeans.spi.project.ProjectFactory;
import org.netbeans.spi.project.ProjectState;
import org.openide.filesystems.FileObject;

/** Registers the regression asset folders with the real NetBeans OpenProjects service. */
public final class FixtureProjectFactory implements ProjectFactory {
    @Override public boolean isProject(FileObject folder) { return folder.getFileObject(".qa-scene-project")!=null; }
    @Override public Project loadProject(FileObject folder,ProjectState state) {
        return isProject(folder) ? new ProjectAssetManager(folder).getProject() : null;
    }
    @Override public void saveProject(Project project) {}
}
