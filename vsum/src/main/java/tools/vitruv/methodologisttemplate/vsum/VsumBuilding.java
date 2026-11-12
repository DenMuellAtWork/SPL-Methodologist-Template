package tools.vitruv.methodologisttemplate.vsum;

import java.io.IOException;
import java.io.UncheckedIOException;

import tools.vitruv.framework.vsum.VirtualModelBuilder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/**
 * Since Vitruvius 4.0, {@link VirtualModelBuilder#buildAndInitialize()} declares {@link IOException} (loading or
 * creating the storage folder). The examples and tests treat it as unrecoverable.
 */
public final class VsumBuilding {

    private VsumBuilding() {
    }

    /** Builds and initialises the VSUM; an {@link IOException} is rethrown as {@link UncheckedIOException}. */
    public static InternalVirtualModel build(VirtualModelBuilder builder) {
        try {
            return builder.buildAndInitialize();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the VSUM", e);
        }
    }
}
