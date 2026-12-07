package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/**
 * Finds the UUID of an element of a VSUM, also of an element deleted by the running propagation.
 *
 * <p>Vitruvius keeps a UUID for every element of a VSUM ({@code vsum/uuid.uuid}); once a propagation deletes an element,
 * the {@link UuidResolver} no longer knows it, so the UUIDs of all elements are remembered when a propagation starts. The
 * UUID is the identifier of an element in the experiment; this class only finds it.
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
     * Creates a lookup for the UUIDs of the given VSUM.
     *
     * @param vsum the VSUM whose UUIDs are looked up, e.g. the one of the scenario R1
     */
    public UuidLookup(InternalVirtualModel vsum) {
        this.vsum = vsum;
    }

    /**
     * Remembers the UUIDs of all elements of the VSUM; call it when a propagation starts.
     *
     * <p>Example: a reaction deletes the BOM item of the old caliper housing (R2); afterwards the resolver no longer knows
     * it, but {@link #uuidOf} still finds its UUID here. The remembered UUIDs are replaced at the next call.
     */
    public void rememberUuids() {
        uuidsBefore = uuidsOfAllElements();
    }

    /** Collects the UUIDs of all elements of the models of the VSUM; elements unknown to the UUID resolver are left out. */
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
     * Returns the UUID of an element of the VSUM, also of one deleted by the running propagation.
     *
     * <p>Null for an element that has none (e.g. created and deleted again within the propagation, or not an element of
     * the VSUM). Example: FrontBrakeDisk of the brake system model has the UUID Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q) in every
     * copy of the initial state.
     *
     * @param element an element of the VSUM (not of a view)
     */
    public Uuid uuidOf(EObject element) {
        UuidResolver resolver = vsum.getUuidResolver();
        // resolver first; an element it no longer knows (deleted by the propagation) has the UUID remembered before it
        return resolver.hasUuid(element) ? resolver.getUuid(element) : uuidsBefore.get(element);
    }
}
