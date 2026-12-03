/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package com.jme3.gde.nmgen.wizard;


import com.jme3.gde.core.sceneexplorer.nodes.actions.AbstractNewSpatialWizardAction;
import com.jme3.gde.core.sceneexplorer.nodes.actions.NewSpatialAction;
import com.jme3.gde.nmgen.NavMeshGenerator;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.Spatial.CullHint;
import com.jme3.terrain.Terrain;
import java.awt.Component;
import java.awt.Dialog;
import java.text.MessageFormat;
import java.util.LinkedList;
import java.util.List;
import javax.swing.JComponent;
import jme3tools.optimize.GeometryBatchFactory;
import org.critterai.nmgen.IntermediateData;
import org.netbeans.api.progress.ProgressHandle;
import org.openide.DialogDisplayer;
import org.openide.WizardDescriptor;

@org.openide.util.lookup.ServiceProvider(service = NewSpatialAction.class)
@SuppressWarnings({"unchecked", "rawtypes"})
public final class NewNavMeshWizardAction extends AbstractNewSpatialWizardAction implements com.jme3.gde.core.sceneexplorer.nodes.actions.NavigationMeshBuilder {

    private WizardDescriptor.Panel[] panels;
    private NavMeshGenerator generator;

    public NewNavMeshWizardAction() {
        name = "NavMesh..";
    }

    @Override
    protected Object showWizard(org.openide.nodes.Node node) {
        WizardDescriptor wizardDescriptor = new WizardDescriptor(getPanels());
        // {0} will be replaced by WizardDesriptor.Panel.getComponent().getName()
        wizardDescriptor.setTitleFormat(new MessageFormat("{0}"));
        wizardDescriptor.setTitle("Create NavMesh");
        if (generator == null)
            generator = new NavMeshGenerator();
        wizardDescriptor.putProperty("generator", generator);

        Dialog dialog = DialogDisplayer.getDefault().createDialog(wizardDescriptor);
        dialog.setVisible(true);
        dialog.toFront();
        boolean cancelled = wizardDescriptor.getValue() != WizardDescriptor.FINISH_OPTION;
        if (!cancelled) {
            return wizardDescriptor;
        }
        return null;
    }

    @Override
    protected Spatial doCreateSpatial(com.jme3.scene.Node rootNode, Object configuration) {
        if (configuration == null) {
            return null;
        }
        ProgressHandle progressHandle = ProgressHandle.createHandle("Generating NavMesh");
        progressHandle.start();
        try {
            WizardDescriptor wizard = (WizardDescriptor)configuration;
            return build(rootNode, pm, (NavMeshGenerator)wizard.getProperty("generator"));
        } finally {
            progressHandle.finish();
        }
    }

    @Override public Spatial buildNavigation(Node input, com.jme3.asset.AssetManager manager, java.util.Map<String,Object> settings) {
        var generator=new NavMeshGenerator();
        for(var entry:settings.entrySet()) {
            switch(entry.getKey()) {
                case "cellSize" -> generator.setCellSize(((Number)entry.getValue()).floatValue());
                case "cellHeight" -> generator.setCellHeight(((Number)entry.getValue()).floatValue());
                case "minTraversableHeight" -> generator.setMinTraversableHeight(((Number)entry.getValue()).floatValue());
                case "maxTraversableStep" -> generator.setMaxTraversableStep(((Number)entry.getValue()).floatValue());
                case "maxTraversableSlope" -> generator.setMaxTraversableSlope(((Number)entry.getValue()).floatValue());
                case "traversableAreaBorderSize" -> generator.setTraversableAreaBorderSize(((Number)entry.getValue()).floatValue());
                case "maxEdgeLength" -> generator.setMaxEdgeLength(((Number)entry.getValue()).floatValue());
                case "edgeMaxDeviation" -> generator.setEdgeMaxDeviation(((Number)entry.getValue()).floatValue());
                case "contourSampleDistance" -> generator.setContourSampleDistance(((Number)entry.getValue()).floatValue());
                case "contourMaxDeviation" -> generator.setContourMaxDeviation(((Number)entry.getValue()).floatValue());
                case "smoothingThreshold" -> generator.setSmoothingThreshold(((Number)entry.getValue()).intValue());
                case "mergeRegionSize" -> generator.setMergeRegionSize(((Number)entry.getValue()).intValue());
                case "minUnconnectedRegionSize" -> generator.setMinUnconnectedRegionSize(((Number)entry.getValue()).intValue());
                case "maxVertsPerPoly" -> generator.setMaxVertsPerPoly(((Number)entry.getValue()).intValue());
                case "clipLedges" -> generator.setClipLedges((boolean)entry.getValue());
                case "useConservativeExpansion" -> generator.setUseConservativeExpansion((boolean)entry.getValue());
                default -> throw new IllegalArgumentException("Unknown navigation option: "+entry.getKey());
            }
        }
        return build(input, manager, generator);
    }

    private Geometry build(Node rootNode, com.jme3.asset.AssetManager manager, NavMeshGenerator generator) {
            Geometry navMesh=new Geometry("NavMesh");
            generator.setIntermediateData(null);

            Mesh mesh = new Mesh();

            GeometryBatchFactory.mergeGeometries(findGeometries(rootNode, new LinkedList<>(), generator, rootNode), mesh);
            Mesh optiMesh = generator.optimize(mesh);
            if(optiMesh == null) return null;

            Material material = new Material(manager, "Common/MatDefs/Misc/Unshaded.j3md");
            material.getAdditionalRenderState().setWireframe(true);
            material.setColor("Color", ColorRGBA.Green);
            navMesh.setMaterial(material);
            navMesh.setMesh(optiMesh);
            navMesh.setCullHint(CullHint.Always);
            navMesh.updateModelBound();
            return navMesh;
    }

    private List<Geometry> findGeometries(Node node, List<Geometry> geometries, NavMeshGenerator generator, Node root) {
        if (node instanceof Terrain terrain) {
            geometries.add(navigationGeometry(node, generator.terrain2mesh(terrain), root));
        } else {
            for (Spatial child : node.getChildren()) {
                if (child instanceof Geometry geometry && geometry.getMesh()!=null) {
                    var mode=geometry.getMesh().getMode();
                    if (mode==Mesh.Mode.Triangles || mode==Mesh.Mode.TriangleStrip || mode==Mesh.Mode.TriangleFan)
                        geometries.add(navigationGeometry(geometry, geometry.getMesh(), root));
                } else if (child instanceof Node branch) {
                    findGeometries(branch, geometries, generator, root);
                }
            }
        }
        return geometries;
    }

    /** The navigation solver consumes only positions and triangles in the selected node's space. */
    private Geometry navigationGeometry(Spatial source, Mesh mesh, Node root) {
        var positions=mesh.getFloatBuffer(com.jme3.scene.VertexBuffer.Type.Position);
        float[] local=new float[mesh.getVertexCount()*3];
        var point=new com.jme3.math.Vector3f();
        for(int i=0;i<local.length;i+=3) {
            point.set(positions.get(i),positions.get(i+1),positions.get(i+2));
            source.localToWorld(point,point);
            root.worldToLocal(point,point);
            local[i]=point.x;
            local[i+1]=point.y;
            local[i+2]=point.z;
        }
        int[] indices=new int[mesh.getTriangleCount()*3];
        int[] triangle=new int[3];
        for(int i=0;i<indices.length;i+=3) {
            mesh.getTriangle(i/3,triangle);
            System.arraycopy(triangle,0,indices,i,3);
        }
        var result=new Mesh();
        result.setBuffer(com.jme3.scene.VertexBuffer.Type.Position,3,local);
        result.setBuffer(com.jme3.scene.VertexBuffer.Type.Index,3,indices);
        result.updateBound();
        return new Geometry("Navigation input",result);
    }

    /**
     * Initialize panels representing individual wizard's steps and sets
     * various properties for them influencing wizard appearance.
     */
    private WizardDescriptor.Panel[] getPanels() {
        if (panels == null) {
            panels = new WizardDescriptor.Panel[]{
                new NewNavMeshWizardPanel1()
            };
            String[] steps = new String[panels.length];
            for (int i = 0; i < panels.length; i++) {
                Component c = panels[i].getComponent();
                // Default step name to component name of panel. Mainly useful
                // for getting the name of the target chooser to appear in the
                // list of steps.
                steps[i] = c.getName();
                if (c instanceof JComponent) { // assume Swing components
                    JComponent jc = (JComponent) c;
                    // Sets step number of a component
                    jc.putClientProperty(WizardDescriptor.PROP_CONTENT_SELECTED_INDEX, i);
                    // Sets steps names for a panel
                    jc.putClientProperty(WizardDescriptor.PROP_CONTENT_DATA, steps);
                    // Turn on subtitle creation on each step
                    jc.putClientProperty(WizardDescriptor.PROP_AUTO_WIZARD_STYLE, Boolean.TRUE);
                    // Show steps on the left side with the image on the background
                    jc.putClientProperty(WizardDescriptor.PROP_CONTENT_DISPLAYED, Boolean.TRUE);
                    // Turn on numbering of all steps
                    jc.putClientProperty(WizardDescriptor.PROP_CONTENT_NUMBERED, Boolean.TRUE);
                }
            }
        }
        return panels;
    }
}
