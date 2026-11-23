"""Adds the cross-tree constraints to the UVL model of an existing initial state (migration of 2026-11-23).

The initial state in vsum/src/test/resources/initialstate was generated before the UVL metamodel could store
constraints. This script adds them without regenerating the other models: it reads the 113 constraints from the
comment lines of feature_constraints.ocl ("-- C004 (KARaceIngSPL.uvl): des.AutonomousBrakeHardware <=> prj.Driverless"),
builds Constraint elements with uvlconstraints.py, stores them in karaceing.uvl (UVLModel.constraints) and adds a UUID
for every new element to vsum/uuid.uuid (same scheme as initstate.py). The feature tree, the other models and the
correspondences stay unchanged. Running it again replaces the constraints.

initstate.py writes the same constraints when the initial state is regenerated from the feature models.

Run:  python3 karaceing-generator/addconstraints.py [<initial state folder>] [<feature_constraints.ocl>]
"""
import base64, hashlib, os, re, sys

from pyecore.resources import ResourceSet, URI

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import uvlcheck as U
import uvlconstraints as UC

TEMPLATE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STATE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(TEMPLATE_DIR, 'vsum', 'src', 'test', 'resources', 'initialstate')
OCL = sys.argv[2] if len(sys.argv) > 2 else os.path.join(TEMPLATE_DIR, 'consistency', 'src', 'main', 'constraints', 'tools', 'vitruv',
                                                         'methodologisttemplate', 'consistency', 'karaceing', 'feature_constraints.ocl')
PLACEHOLDER = 'file:/KARACEING_INITIAL_STATE'
LINE = re.compile(r'^-- (C\d{3}) \(([^)]*)\): (.*)$')

rs = ResourceSet()
mm = rs.get_resource(URI(os.path.join(TEMPLATE_DIR, 'model', 'src', 'main', 'ecore', 'UVL.ecore'))).contents[0]
rs.metamodel_registry[mm.nsURI] = mm
resource = rs.get_resource(URI(os.path.join(STATE, 'karaceing.uvl')))
uvl = resource.contents[0]

features = {}
for o in uvl.eAllContents():
    if o.eClass.name == 'Feature':
        assert o.name not in features, f'feature names must be unique: {o.name}'
        features[o.name] = o


def feature(qualified):
    name = qualified.split('.')[-1]
    if name not in features:
        raise KeyError(f'feature {name} of a constraint is not in the feature model')
    return features[name]


items = []
for line in open(OCL, encoding='utf-8'):
    m = LINE.match(line.rstrip('\n'))
    if m:
        items.append((m.group(1), U.parse_expr(m.group(3))))
assert items, f'no constraints found in {OCL}'
uvl.constraints = UC.constraints(mm, items, feature)
resource.save()


# ---- UUIDs of the new elements (as initstate.py) ---------------------------------------------------------------
def path_segments(o):
    segs = []
    while o.eContainer() is not None:
        f = o.eContainmentFeature()
        c = o.eContainer()
        segs.append(f'@{f.name}.{list(c.eGet(f)).index(o)}' if f.many else f'@{f.name}')
        o = c
    return list(reversed(segs))


def uuid_for(key):
    digest = base64.urlsafe_b64encode(hashlib.sha1(key.encode()).digest()[:16]).decode().rstrip('=')
    return 'ord__' + digest


prefix = f'{PLACEHOLDER}/karaceing.uvl#/0/@constraints'
uuid_file = os.path.join(STATE, 'vsum', 'uuid.uuid')
lines = [l for l in open(uuid_file, encoding='utf-8').read().splitlines() if l and not l.split('|', 1)[1].startswith(prefix)]
new = [uvl.constraints] + list(uvl.constraints.eAllContents())
for o in new:
    hid = f'{PLACEHOLDER}/karaceing.uvl#/0/' + '/'.join(path_segments(o))
    lines.append(f'{uuid_for(hid)}|{hid}')
with open(uuid_file, 'w', encoding='utf-8') as fh:
    fh.write('\n'.join(lines) + '\n')
print(f'{len(items)} constraints added to {os.path.relpath(resource.uri.plain, TEMPLATE_DIR) if hasattr(resource.uri, "plain") else "karaceing.uvl"}; '
      f'{len(new)} new elements, uuid.uuid has {len(lines)} entries')
