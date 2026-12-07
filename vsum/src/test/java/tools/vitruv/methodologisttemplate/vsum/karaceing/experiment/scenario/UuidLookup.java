package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/**
 * Looks up the UUID Vitruvius keeps for every element of a VSUM ({@code vsum/uuid.uuid}), also of elements deleted by the
 * running propagation (the {@link UuidResolver} no longer knows them). The UUID is the identifier of an element in the
 * experiment; this class only finds it.
 *
 * <p>Every scenario runs on its own copy of the initial state; the copies share the UUIDs of the initial state, so an
 * element of the initial state has the same UUID in all of them and the elements changed by two scenarios can be compared
 * by UUID. Elements created by a scenario get a new random UUID and never match an element of another scenario.
 *
 * <p>Only elements of the VSUM have a UUID, not the copies in a view: use it on the changes of a
 * {@link tools.vitruv.change.composite.description.PropagatedChange}, which refer to the elements of the VSUM.
 */
public final class UuidLookup {

    /** The VSUM whose UUIDs are looked up. */
    private final InternalVirtualModel vsum;
    /** The UUIDs of all elements before the running propagation: the UUIDs of elements deleted by it. */
    private Map<EObject, Uuid> uuidsBefore = Map.of();

    /**
     * @param vsum the VSUM whose UUIDs are looked up, e.g. the one of the scenario R1
     */
    public UuidLookup(InternalVirtualModel vsum) {
        this.vsum = vsum;
    }

    /**
     * Remembers the UUIDs of all elements; call it when a propagation starts. Example: a reaction deletes the BOM item of
     * the old caliper housing (R2); afterwards the resolver no longer knows it, {@link #uuidOf} still finds its UUID here.
     */
    public void rememberUuids() {
        uuidsBefore = uuidsOfAllElements();
    }

    /** The UUIDs of all elements of the models of the VSUM; elements unknown to the UUID resolver are left out. */
    private Map<EObject, Uuid> uuidsOfAllElements() {
        UuidResolver resolver = vsum.getUuidResolver();
        Map<EObject, Uuid> uuids = new HashMap<>();
        for (Resource resource : vsum.getViewSourceModels()) {
            resource.getAllContents().forEachRemaining(element -> {
                if (resolver.hasUuid(element)) {
                    uuids.put(element, resolver.getUuid(element));
                }
            });
        }
        return uuids;
    }

    /**
     * The UUID of an element of the VSUM; for an element deleted by the running propagation its UUID from before. Null for
     * an element that has none (created and deleted again within the propagation). Example: FrontBrakeDisk of the
     * brake system model has the UUID Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q) in every copy of the initial state.
     *
     * @param element an element of the VSUM (not of a view)
     */
    public Uuid uuidOf(EObject element) {
        UuidResolver resolver = vsum.getUuidResolver();
        return resolver.hasUuid(element) ? resolver.getUuid(element) : uuidsBefore.get(element);
    }
}
