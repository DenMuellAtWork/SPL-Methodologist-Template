package tools.vitruv.methodologisttemplate.vsum;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.emf.common.util.URI;

import UVLPackage.FeatureTree;
import UVLPackage.Mandatory;
import UVLPackage.UVLModel;
import UVLPackage.uvlFactory;
import brakesystem.Brakesystem;
import brakesystem.BrakesystemFactory;
import configurationPackage.Configuration;
import configurationPackage.ConfigurationPackageFactory;
import edu.kit.ipd.sdq.metamodels.cad.BooleanParameter;
import edu.kit.ipd.sdq.metamodels.cad.CAD_Model;
import edu.kit.ipd.sdq.metamodels.cad.CadFactory;
import edu.kit.ipd.sdq.metamodels.cad.Namespace;
import edu.kit.ipd.sdq.metamodels.cad.NumericParameter;
import edu.kit.ipd.sdq.metamodels.cad.StringParameter;
import tools.vitruv.change.propagation.ChangePropagationMode;
import tools.vitruv.change.propagation.ChangePropagationSpecification;
import tools.vitruv.change.testutils.TestUserInteraction;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.ViewTypeFactory;
import tools.vitruv.framework.vsum.VirtualModel;
import tools.vitruv.framework.vsum.VirtualModelBuilder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

public class TestUtil {

    public TestUserInteraction userInteraction = new TestUserInteraction();

    public InternalVirtualModel createDefaultVirtualModel(Path projectPath, Iterable<ChangePropagationSpecification> additionalCPS) {
        InternalVirtualModel model = tools.vitruv.methodologisttemplate.vsum.VsumBuilding.build(new VirtualModelBuilder()
                .withStorageFolder(projectPath)
                .withUserInteractorForResultProvider(
                        new TestUserInteraction.ResultProvider(userInteraction))
                .withChangePropagationSpecifications(additionalCPS)
                );
        model.setChangePropagationMode(ChangePropagationMode.TRANSITIVE_CYCLIC);
        return model;
    }

    public void registerRootFMObjects(VirtualModel virtualModel, Path filePath) {
        CommittableView view = getDefaultView(virtualModel,
                List.of(UVLModel.class))
                .withChangeRecordingTrait();
        modifyView(view, (CommittableView v) -> {
            v.registerRoot(
                    uvlFactory.eINSTANCE.createUVLModel(),
                    URI.createFileURI(filePath.toString() + "/brake.uvl"));
        });

    }

     public void registerBSRootObjects(VirtualModel virtualModel, Path filePath) {
        CommittableView view = getDefaultView(virtualModel,
                List.of(Brakesystem.class))
                .withChangeRecordingTrait();
        modifyView(view, (CommittableView v) -> {
            v.registerRoot(
                    BrakesystemFactory.eINSTANCE.createBrakesystem(),
                    URI.createFileURI(filePath.toString() + "/brakesystem.model"));
        });

    }

    public void registerCADRootObjects(VirtualModel virtualModel, Path filePath) {
        CommittableView view = getDefaultView(virtualModel,
                List.of(CAD_Model.class))
                .withChangeRecordingTrait();
        modifyView(view, (CommittableView v) -> {
            v.registerRoot(
                    CadFactory.eINSTANCE.createCAD_Model(),
                    URI.createFileURI(filePath.toString() + "/brake.cad"));
        });

    }

    public void modifyView(CommittableView view, Consumer<CommittableView> modificationFunction) {
        modificationFunction.accept(view);
        view.commitChanges();
    }

    // See https://github.com/vitruv-tools/Vitruv/issues/717 for more information
    // about the rootTypes
    public View getDefaultView(VirtualModel vsum, Collection<Class<?>> rootTypes) {
        var selector = vsum.createSelector(ViewTypeFactory.createIdentityMappingViewType("default"));
        selector.getSelectableElements().stream()
                .filter(element -> rootTypes.stream().anyMatch(it -> it.isInstance(element)))
                .forEach(it -> selector.setSelected(it, true));
        return selector.createView();
    }

    /**
     * Tests whether there exists a StringParameter for namespace with the given name and value.
     * @param namespace - Namespace
     * @param name - String
     * @param value - String
     * @return boolean
     */
    public static boolean expectStringParameter(Namespace namespace, String name, String value) {
        return namespace.getParameters().stream()
            .filter(param -> param instanceof StringParameter)
            .map(param -> (StringParameter) param)
            .anyMatch(param -> param.getName().equals(name) && param.getValue().equals(value));
    }

    /**
     * Tests whether there exists a NumericParameter for namespace with the given name and value.
     * @param namespace - Namespace
     * @param name - String
     * @param value - float
     * @return boolean
     */
    public static boolean expectNumericParameter(Namespace namespace, String name, float value) {
        return namespace.getParameters().stream()
            .filter(param -> param instanceof NumericParameter)
            .map(param -> (NumericParameter) param)
            .anyMatch(param -> param.getName().equals(name) && param.getValue() == value);
    }

    /**
     * Tests whether there exists a BooleanParameter for namespace with the given name and value.
     * @param namespace - Namespace
     * @param name - String
     * @param value - boolean
     * @return boolean
     */
    public static boolean expectBooleanParameter(Namespace namespace, String name, boolean value) {
        return namespace.getParameters().stream()
            .filter(param -> param instanceof BooleanParameter)
            .map(param -> (BooleanParameter) param)
            .anyMatch(param -> param.getName().equals(name) && param.isValue() == value);
    }


     public static FeatureTree createDefaultFMTree(){
        FeatureTree featureTree = uvlFactory.eINSTANCE.createFeatureTree();
        UVLPackage.Feature root = uvlFactory.eINSTANCE.createFeature();
        root.setName("Root");
        
        Mandatory Rootgroup = uvlFactory.eINSTANCE.createMandatory();
        Rootgroup.getFeature().add(root);
        root.setGroup(Rootgroup);

        featureTree.setRoot(Rootgroup);

        return featureTree;
    }


    public static boolean assertView(View view, Function<View, Boolean> viewAssertionFunction) {
		return viewAssertionFunction.apply(view);
	}

    public Configuration createDefaultConfig(){
        Configuration config = ConfigurationPackageFactory.eINSTANCE.createConfiguration();
        config.setName("Default");
        config.setPLVersion(0);
        return config;
    }



}
