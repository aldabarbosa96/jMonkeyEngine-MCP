import com.jme3.export.binary.BinaryExporter;
import com.jme3.scene.Node;
import java.nio.file.Path;
import java.util.List;

/** Minimal binary assets for opening a closed project before the editor has started. */
class SyntheticScenes {
    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        for (String name : List.of("First", "Second", "Alternate")) {
            BinaryExporter.getInstance().save(new Node(name), directory.resolve(name + ".j3o").toFile());
        }
    }
}
