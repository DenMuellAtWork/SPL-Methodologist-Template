"""Build the interactive explorer of the KA-RaceIng initial state (explorer.html) from data.json."""
import json, os
HERE = os.path.dirname(os.path.abspath(__file__))

d = json.load(open(os.path.join(HERE, 'data.json')))
classes = sorted({e['c'] for e in d['els']})
ci = {c: i for i, c in enumerate(classes)}
TAG = {'': 0, 'overlap': 1, 'requirement': 2}
packed = dict(
    files=d['files'],
    meta=['UVL.ecore', 'configurationsMM.ecore', 'requirements.ecore', 'cad.ecore', 'cad.ecore', 'cad.ecore', 'cad.ecore',
          'electrical.ecore', 'simuLink.ecore', 'thermal.ecore', 'testbench.ecore', 'bom.ecore', 'brakesystem.ecore'],
    role=['Problem space', 'Problem space', 'PRJ', 'DES', 'CRASH', 'KIN', 'AERO', 'ELEC', 'SIM', 'THERMO', 'VAL', 'linked to CAD', 'linked to DES'],
    classes=classes,
    e=[[e['m'], -1 if e['p'] is None else e['p'], ci[e['c']], e['n'] if e['n'] is not None else 0] + ([1 if e['s'] else 0] if 's' in e else [])
       for e in d['els']],
    c=[[a, b, TAG[t]] for a, b, t in d['corr']],
)
# overlap kinds (docs/OVERLAP_CATALOGUE.md): correspondence index -> kind, plus the kind descriptions
ov = os.path.join(HERE, 'overlaps.json')
if os.path.exists(ov):
    cat = json.load(open(ov))
    idx = {}
    for i, e in enumerate(d['els']):
        f = d['files'][e['m']]
        idx[(f, e['n'] if e['p'] is not None else '<root>')] = i
    by_pair = {}
    for o in cat['overlaps']:
        (fa, na), (fb, nb) = o['a'].split(':', 1), o['b'].split(':', 1)
        a, b = idx.get((fa, na)), idx.get((fb, nb))
        if a is not None and b is not None:
            by_pair[(min(a, b), max(a, b))] = o['kind']
    packed['ok'] = {str(i): by_pair[(min(a, b), max(a, b))] for i, (a, b, t) in enumerate(d['corr'])
                    if t == 'overlap' and (min(a, b), max(a, b)) in by_pair}
    packed['kinds'] = cat['kinds']
# VitruvOCL constraints of the feature model (feature_tree.ocl, feature_constraints.ocl) and the results of the
# FeatureModelConstraintsTest (snapshots, if recorded)
import re
OCL_DIR = os.path.join(os.path.dirname(os.path.dirname(HERE)), 'consistency', 'src', 'main', 'constraints', 'tools', 'vitruv',
                       'methodologisttemplate', 'consistency', 'karaceing')
TESTS_DIR = os.path.join(os.path.dirname(os.path.dirname(HERE)), 'vsum', 'src', 'test', 'java', 'tools', 'vitruv', 'methodologisttemplate',
                         'vsum', 'karaceing')


def parse_ocl(path, kind):
    rules, skipped, comment = [], [], []
    lines = open(path, encoding='utf-8').read().split('\n')
    i = 0
    while i < len(lines):
        line = lines[i]
        m = re.match(r'context\s+(\S+)\s+inv\s+(\w+)\s*:', line)
        if m:
            body, sev, msg = [], 'WARNING', ''
            i += 1
            while i < len(lines) and lines[i].strip():
                t = lines[i].strip()
                if t.startswith('@severity'):
                    sev = t.split()[1]
                elif t.startswith('@message'):
                    msg = t[len('@message'):].strip().strip('"')
                else:
                    body.append(lines[i][4:] if lines[i].startswith('    ') else lines[i])
                i += 1
            value = ''
            for c in list(comment):
                if c.startswith('-- Value comparison not checkable'):
                    value = c.split(':', 1)[1].split('. Only')[0].strip()
                    comment.remove(c)
            text = ' '.join(c[2:].strip() for c in comment).strip()
            src = ''
            mm = re.match(r'(C\d{3}) \(([^)]*)\): (.*)', text)
            if mm:
                src, text = mm.group(2), mm.group(3)
            elif text.startswith(m.group(2).split('_')[0] + ':'):
                text = text.split(':', 1)[1].strip()
            rules.append(dict(id=m.group(2), kind=kind, ctx=m.group(1), sev=sev, msg=msg, text=text, src=src, value=value, ocl='\n'.join(body)))
            comment = []
            continue
        if line.startswith('--'):
            sk = re.match(r'--\s+(C\d{3}): (.*)', line)
            if sk and 'Value comparisons not checked' in ''.join(lines[max(0, i - 20):i]):
                skipped.append(dict(id=sk.group(1), src='', text=sk.group(2)))
            elif not line.startswith('-- ---'):
                comment.append(line)
        else:
            comment = []
        i += 1
    return rules, skipped


tree_rules, _ = parse_ocl(os.path.join(OCL_DIR, 'feature_tree.ocl'), 'tree')
cross_rules, skipped = parse_ocl(os.path.join(OCL_DIR, 'feature_constraints.ocl'), 'cross')
snap_dir = os.environ.get('KARACEING_SNAPSHOTS', '/home/claude/snapshots')
demos = []
src = open(os.path.join(TESTS_DIR, 'FeatureModelConstraintsTest.java')).read()
for t in re.finditer(r'@DisplayName\("([^"]*)"\)\s*public void (\w+)\(\)', src):
    f = os.path.join(snap_dir, 'FeatureModelConstraintsTest.' + t.group(2), 'ocl.json')
    if os.path.exists(f):
        o = json.load(open(f))
        demos.append(dict(title=t.group(1), n=o['constraints'], v=list(dict.fromkeys(x['constraint'] for x in o['violations'])),
                          m=list(dict.fromkeys(x['message'] for x in o['violations']))))
feature_idx = {e['n']: i for i, e in enumerate(d['els']) if e['c'] == 'Feature' and d['files'][e['m']] == 'karaceing.uvl'}
packed['ocl'] = dict(rules=tree_rules + cross_rules, skipped=skipped, demos=demos, features=feature_idx)
print('ocl rules', len(tree_rules), len(cross_rules), 'skipped', len(skipped), 'demo tests', len(demos))
sc = os.path.join(HERE, 'scenarios.json')
if os.path.exists(sc):
    packed['sc'] = json.load(open(sc))
data = json.dumps(packed, separators=(',', ':'))
html = open(os.path.join(HERE, 'explorer_template.html')).read().replace('/*__DATA__*/null', data)
open(os.path.join(os.path.dirname(os.path.dirname(HERE)), 'docs', 'initial_state_explorer.html'), 'w').write(html)
print(len(html))
