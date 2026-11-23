"""Cross-tree constraints of the feature model as instances of UVL.ecore.

Since 2026-11-23 the UVL metamodel can store constraints completely (UVL.ecore: Constraint.name, Reference.feature,
Negation.formula, ParenthesisConst.formula, TermReference.feature, Constant.value, containment for the operands and
operators). This module turns the expressions of uvlcheck.parse_expr into model elements:

    ('var', q)            -> Reference(feature = <Feature q>)
    ('not', e)            -> Negation(formula = e)
    ('and' | 'or' | 'imp' | 'iff', a, b)
                          -> BinaryConst(has = And | LogicalOr | Implication | Equivalence, connects = [a, b])
    ('cmp', op, a, b)     -> Predicate(has = Equals | Unequals | Greather | Lesser | GreatherEquals | LesserEquals,
                                       connects = [term a, term b])
  terms:
    ('var', q)            -> TermReference(feature = <Feature q>)
    ('num', v)            -> Constant(value = v)
    ('ar', op, a, b)      -> ParenthesisExpression(term = BinaryExpression(has = Add | Subtract | Multiply | Division,
                                                                           connects = [a, b]))

Used by initstate.py (initial state) and addconstraints.py (adds the constraints to an existing initial state).
The VitruvOCL invariants are generated from these model elements by the Java class
consistency/.../UVLConstraintsToVitruvOCL (and, equivalently, from the .uvl files by oclgen.py).
"""

LOGICAL = {'and': 'And', 'or': 'LogicalOr', 'imp': 'Implication', 'iff': 'Equivalence'}
COMPARISON = {'==': 'Equals', '!=': 'Unequals', '>': 'Greather', '<': 'Lesser', '>=': 'GreatherEquals', '<=': 'LesserEquals'}
ARITHMETIC = {'+': 'Add', '-': 'Subtract', '*': 'Multiply', '/': 'Division'}


def _new(mm, cls, **kw):
    o = mm.getEClassifier(cls)()
    for k, v in kw.items():
        if isinstance(v, list):
            getattr(o, k).extend(v)
        else:
            setattr(o, k, v)
    return o


def formula(mm, e, feature):
    """Formula element for the expression e; feature(name) returns the Feature element of a feature name."""
    k = e[0]
    if k == 'var':
        return _new(mm, 'Reference', feature=feature(e[1]))
    if k == 'not':
        return _new(mm, 'Negation', formula=formula(mm, e[1], feature))
    if k in LOGICAL:
        return _new(mm, 'BinaryConst', has=_new(mm, LOGICAL[k]), connects=[formula(mm, e[1], feature), formula(mm, e[2], feature)])
    if k == 'cmp':
        return _new(mm, 'Predicate', has=_new(mm, COMPARISON[e[1]]), connects=[term(mm, e[2], feature), term(mm, e[3], feature)])
    raise ValueError(f'not a Boolean formula: {e}')


def term(mm, e, feature):
    k = e[0]
    if k == 'var':
        return _new(mm, 'TermReference', feature=feature(e[1]))
    if k == 'num':
        return _new(mm, 'Constant', value=float(e[1]))
    if k == 'ar':
        inner = _new(mm, 'BinaryExpression', has=_new(mm, ARITHMETIC[e[1]]), connects=[term(mm, e[2], feature), term(mm, e[3], feature)])
        return _new(mm, 'ParenthesisExpression', term=inner)
    raise ValueError(f'not a term: {e}')


def constraints(mm, named_expressions, feature):
    """Constraints element with one Constraint(name, formula) per (name, expression), in the given order."""
    cs = _new(mm, 'Constraints')
    for name, e in named_expressions:
        cs.constraint.append(_new(mm, 'Constraint', name=name, formula=formula(mm, e, feature)))
    return cs


def referenced_names(e):
    """Feature names an expression refers to (formula or term)."""
    if e[0] == 'var':
        return [e[1]]
    out = []
    for x in e[1:]:
        if isinstance(x, tuple):
            out += referenced_names(x)
    return out
