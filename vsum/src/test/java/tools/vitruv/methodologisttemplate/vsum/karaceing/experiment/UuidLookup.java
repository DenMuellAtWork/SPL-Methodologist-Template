package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ModelElementUtil.qualifiedName;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ModelElementUtil;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil;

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
final class UuidLookup {

    /** The VSUM whose UUIDs are looked up. */
    private final InternalVirtualModel vsum;
    /** A readable name per UUID, only for printing (see {@link ModelElementUtil#qualifiedName}). */
    private final Map<Uuid, String> labels = new HashMap<>();
    /** The UUIDs of all elements before the running propagation: the UUIDs of elements deleted by it. */
    private Map<EObject, Uuid> uuidsBefore = Map.of();

    /**
     * @param vsum the VSUM whose UUIDs are looked up, e.g. the one of the scenario R1
     */
    UuidLookup(InternalVirtualModel vsum) {
        this.vsum = vsum;
    }

    /**
     * Remembers the UUIDs of all elements; call it when a propagation starts. Example: a reaction deletes the BOM item of
     * the old caliper housing (R2); afterwards the resolver no longer knows it, {@link #uuidOf} still finds its UUID here.
     */
    void rememberUuids() {
        uuidsBefore = VsumUtil.uuidsOfAllElements(vsum);
    }

    /**
     * The UUID of an element of the VSUM; for an element deleted by the running propagation its UUID from before. Null for
     * an element that has none (created and deleted again within the propagation). Example: FrontBrakeDisk of the
     * brake system model has the UUID Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q) in every copy of the initial state.
     *
     * @param element an element of the VSUM (not of a view)
     */
    Uuid uuidOf(EObject element) {
        UuidResolver resolver = vsum.getUuidResolver();
        Uuid uuid = resolver.hasUuid(element) ? resolver.getUuid(element) : uuidsBefore.get(element);
        if (uuid != null) {
            labels.putIfAbsent(uuid, qualifiedName(element));
        }
        return uuid;
    }

    /**
     * The readable name of the element with this UUID, e.g. "des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk"; "?" if
     * {@link #uuidOf} was never called for the element.
     */
    String label(Uuid uuid) {
        return labels.getOrDefault(uuid, "?");
    }

    /**
     * "label [uuid]" per element, sorted by label, e.g.
     * "[des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk [Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q)]]".
     */
    String describe(Collection<Uuid> uuids) {
        List<String> described = uuids.stream().map(uuid -> label(uuid) + " [" + uuid + "]").sorted().collect(Collectors.toList());
        return described.toString();
    }
}
