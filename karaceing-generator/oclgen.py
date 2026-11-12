"""Generate the cross-tree constraints of the KA-RaceIng feature model as VitruvOCL (OCL#) constraints.

The UVL metamodel of the template cannot express cross-tree constraints (see KARACEING.md), so the 113 constraints
of the stakeholder-role feature models are not part of the UVL model in the VSUM. They are checked on the
configurations of the VSUM with VitruvOCL instead:

    consistency/src/main/constraints/tools/vitruv/methodologisttemplate/consistency/karaceing/feature_constraints.ocl

Every Boolean constraint becomes one invariant on configurationPackage::Configuration; a feature reference X is
"X is selected in the configuration", i.e. self.feature.exists(f | f.name == "X" and f.isSelected). The numbering
C001 ... C113 is the same as in initstate.py (overlaps derived from constraints refer to it). The message names the
violating configuration ({self.name}: the car, e.g. "EV3").

Constraints that compare values of typed features (e.g. FS2025 => ScatterShieldMinThickness == 2) cannot be checked
completely on configurations: the configuration metamodel stores no feature values. Only their
presence part is checked (the typed feature is selected); the value comparison is documented in the file
(decision 2026-10-26, when scenarios 2 and 5 became executable).

The tree structure (root, parent/child, group kinds) is not generated: feature_tree.ocl checks it generically
against the feature tree in the VSUM.

Run:  KARACEING_SPL=<path to SPL_FeatureModels_v2_Stakeholders> python3 karaceing-generator/oclgen.py
"""
import os, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import uvlcheck as U

TEMPLATE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SPL = os.environ.get('KARACEING_SPL', os.path.join(os.path.dirname(TEMPLATE_DIR), 'SPL_FeatureModels_v2_Stakeholders'))
OUT = os.path.join(TEMPLATE_DIR, 'consistency', 'src', 'main', 'constraints', 'tools', 'vitruv', 'methodologisttemplate',
                   'consistency', 'karaceing', 'feature_constraints.ocl')
ROLES = ['prj', 'des', 'crash', 'kin', 'aero', 'thermo', 'elec', 'sim', 'val']

M = f'{SPL}/models/'
feats, cons, roots = U.load_composite([(M + 'KARaceIngSPL.uvl', '')] + [(M + r.upper() + '.uvl', r + '.') for r in ROLES])
short = {q: q.split('.')[-1] for q in feats}
assert len(set(short.values())) == len(short), 'feature names must be unique without the role prefix'

PREC = {'iff': 1, 'imp': 2, 'or': 3, 'and': 4}


def text(e, parent=0, qualified=True):
    """Constraint text (same rendering as initstate.py); qualified=False uses the feature names of the UVL model."""
    k = e[0]
    if k == 'var':
        return e[1] if qualified else short[e[1]]
    if k == 'num':
        v = e[1]
        return str(int(v)) if float(v).is_integer() else str(v)
    if k == 'not':
        return '!' + text(e[1], 5, qualified)
    if k in PREC:
        op = {'iff': '<=>', 'imp': '=>', 'or': '|', 'and': '&'}[k]
        s = f'{text(e[1], PREC[k] + (1 if k == "imp" else 0), qualified)} {op} {text(e[2], PREC[k], qualified)}'
        return f'({s})' if PREC[k] < parent or (k == 'imp' and parent == PREC[k] + 1) else s
    if k == 'cmp':
        return f'{text(e[2], 6, qualified)} {e[1]} {text(e[3], 6, qualified)}'
    if k == 'ar':
        return f'({text(e[2], 7, qualified)} {e[1]} {text(e[3], 7, qualified)})'
    raise ValueError(e)


def kinds(e, acc):
    acc.add(e[0])
    for x in e[1:]:
        if isinstance(x, tuple):
            kinds(x, acc)
    return acc


def selected(q):
    return f'self.feature.exists(f | f.name == "{short[q]}" and f.isSelected)'


def ocl(e):
    """UVL expression -> OCL# expression over the configuration (always fully parenthesised). A value comparison of a
    typed feature (X == 220) is checked for its presence part only: the typed feature is selected."""
    k = e[0]
    if k == 'var':
        return selected(e[1])
    if k == 'not':
        return f'(not {ocl(e[1])})'
    if k == 'and':
        return f'({ocl(e[1])} and {ocl(e[2])})'
    if k == 'or':
        return f'({ocl(e[1])} or {ocl(e[2])})'
    if k == 'imp':
        return f'({ocl(e[1])} implies {ocl(e[2])})'
    if k == 'iff':
        a, b = ocl(e[1]), ocl(e[2])
        return f'(({a} implies {b}) and ({b} implies {a}))'
    if k == 'cmp':
        vs = [v for v in dict.fromkeys(vars_of(e))]
        return '(' + ' and '.join(selected(v) for v in vs) + ')' if len(vs) > 1 else selected(vs[0])
    raise ValueError(f'not a constraint: {e}')


def vars_of(e):
    if e[0] == 'var':
        return [e[1]]
    out = []
    for x in e[1:]:
        if isinstance(x, tuple):
            out += vars_of(x)
    return out


def value_parts(e):
    """The value comparisons of a constraint (as text)."""
    if e[0] == 'cmp':
        return [text(e)]
    out = []
    for x in e[1:]:
        if isinstance(x, tuple):
            out += value_parts(x)
    return out


def wrap(expr, width=110, indent='    '):
    """Break the expression after 'implies' / 'and' / 'or' at nesting depth 1 for readability."""
    if len(expr) + len(indent) <= width:
        return indent + expr
    out, depth, cur = [], 0, ''
    tokens = expr.split(' ')
    for t in tokens:
        cur = (cur + ' ' + t) if cur else t
        depth += t.count('(') - t.count(')')
        if t in ('implies', 'and', 'or') and depth <= 1 and len(cur) > 40:
            out.append(cur); cur = ''
    if cur:
        out.append(cur)
    return '\n'.join(indent + ('' if i == 0 else '    ') + l for i, l in enumerate(out))


lines = ['-- KA-RaceIng product line: cross-tree constraints of the feature model as VitruvOCL (OCL#) constraints.',
         '-- GENERATED by karaceing-generator/oclgen.py from the stakeholder-role feature models',
         '-- (SPL_FeatureModels_v2_Stakeholders/models/*.uvl); do not edit by hand.',
         '--',
         '-- Each invariant checks one constraint on every configuration of the VSUM. "X" stands for "the feature X is',
         '-- selected in the configuration": self.feature.exists(f | f.name == "X" and f.isSelected). A feature that is',
         '-- not (or no longer) part of a configuration counts as not selected.',
         '-- The tree structure of the feature model is checked by feature_tree.ocl.',
         '']
boolean, numeric = [], []
for i, (e, raw, src) in enumerate(cons, 1):
    name = f'C{i:03d}'
    values = value_parts(e)
    (numeric if values else boolean).append((name, values))
    lines += [f'-- {name} ({os.path.basename(src)}): {text(e)}']
    if values:
        lines += [f'-- Value comparison not checkable on configurations (no values): {"; ".join(values)}. Only the presence part is checked.']
    lines += [f'context configurationPackage::Configuration inv {name}:',
              '    @severity CRITICAL',
              f'    @message "Configuration {{self.name}} violates {name}: {text(e, qualified=False)}' + (' (presence part)' if values else '') + '"',
              wrap(ocl(e)),
              '']
lines += ['-- ---------------------------------------------------------------------------------------------------------',
          f'-- Value comparisons not checked on configurations ({len(numeric)} constraints): the configuration metamodel',
          '-- stores no values of typed features, so only the presence part of these constraints is checked above',
          '-- (decision 2026-10-26).']
for name, values in numeric:
    lines.append(f'--   {name}: {"; ".join(values)}')
lines.append('')
os.makedirs(os.path.dirname(OUT), exist_ok=True)
open(OUT, 'w', encoding='utf-8').write('\n'.join(lines))
print(f'{len(boolean) + len(numeric)} constraints written to {os.path.relpath(OUT, TEMPLATE_DIR)} ({len(numeric)} with a value comparison: presence part only)')
