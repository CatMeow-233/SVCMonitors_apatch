"""
Structured query language for event search.

Grammar (whitespace-separated tokens, AND joined):

    field=value           exact match (string or int)
    field!=value          not equal
    field~value           substring contains (string fields)
    field>N  field<N      numeric comparisons
    field>=N field<=N
    field=LO..HI          inclusive range (ints only)
    flag                  bool field truthy (e.g. antidebug, has_retval)
    "any other token"     fallback full-text substring match

Supported fields: name, comm, nr, pid, tid, uid, tgid, seq, ret, retval,
                  antidebug, has_retval.

Returns a predicate `fn(ev) -> bool`. Empty/blank query -> accept-all.

The predicate is combined with the caller's existing pid/nr/name/comm kwargs
in EventStore.search — it does NOT replace them.
"""

import json
import operator
import re

_BOOL_FLAGS = ("antidebug", "has_retval")
_INT_FIELDS = ("nr", "pid", "tid", "uid", "tgid", "seq", "ret", "retval")

# Ordered longest-first so '!=' matches before '=' during token parsing.
_OPS = (
    ("!=", operator.ne),
    (">=", operator.ge),
    ("<=", operator.le),
    (">", operator.gt),
    ("<", operator.lt),
    ("~", None),   # special: contains
    ("=", operator.eq),
)


def _tokenize(q):
    """Split on whitespace but keep "quoted tokens" intact."""
    out = []
    i = 0
    n = len(q)
    while i < n:
        c = q[i]
        if c.isspace():
            i += 1
            continue
        if c in ('"', "'"):
            quote = c
            j = i + 1
            while j < n and q[j] != quote:
                j += 1
            out.append(q[i + 1:j])
            i = j + 1
        else:
            j = i
            while j < n and not q[j].isspace():
                j += 1
            out.append(q[i:j])
            i = j
    return out


def _coerce(field, value):
    if field in _INT_FIELDS:
        try:
            if value.startswith("0x"):
                return int(value, 16)
            return int(value)
        except (ValueError, AttributeError):
            return value
    return value


def _get(ev, field):
    # 'retval' and 'ret' are aliases at the upstream protocol level
    if field == "retval" and "retval" not in ev and "ret" in ev:
        return ev.get("ret")
    if field == "ret" and "ret" not in ev and "retval" in ev:
        return ev.get("retval")
    return ev.get(field)


def _make_predicate(field, op_str, rhs):
    if op_str == "~":
        needle = str(rhs).lower()
        return lambda ev, f=field, n=needle: n in str(_get(ev, f) or "").lower()

    if op_str == "=" and ".." in rhs and field in _INT_FIELDS:
        lo, _, hi = rhs.partition("..")
        try:
            lo_i, hi_i = int(lo), int(hi)
        except ValueError:
            lo_i = hi_i = None
        if lo_i is not None:
            return lambda ev, f=field, a=lo_i, b=hi_i: (
                isinstance(_get(ev, f), int) and a <= _get(ev, f) <= b
            )

    coerced = _coerce(field, rhs)
    for raw, fn in _OPS:
        if raw == op_str and fn is not None:
            return lambda ev, f=field, o=fn, v=coerced: (
                _get(ev, f) is not None and _cmp(_get(ev, f), o, v)
            )
    return lambda ev: True


def _cmp(a, op_fn, b):
    # For eq/ne with string fields, allow matching with coerced int against string
    try:
        if isinstance(a, int) and not isinstance(b, int):
            try:
                b = int(b)
            except (TypeError, ValueError):
                return False
        return op_fn(a, b)
    except TypeError:
        return False


_TOKEN_OP_RE = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)(!=|>=|<=|~|>|<|=)(.+)$")


def parse_query(q):
    """Return (predicate, full_text_terms). Empty q -> trivial accept-all."""
    if not q or not q.strip():
        return (lambda ev: True), []

    preds = []
    fulltext = []
    for tok in _tokenize(q):
        low = tok.lower()
        if low in _BOOL_FLAGS:
            preds.append(lambda ev, k=low: bool(ev.get(k)))
            continue

        m = _TOKEN_OP_RE.match(tok)
        if m:
            field = m.group(1).lower()
            op_str = m.group(2)
            rhs = m.group(3)
            preds.append(_make_predicate(field, op_str, rhs))
            continue

        fulltext.append(tok.lower())

    def check(ev):
        for p in preds:
            if not p(ev):
                return False
        if fulltext:
            # Full-text fallback: serialize once per event.
            j = json.dumps(ev, ensure_ascii=False).lower()
            for t in fulltext:
                if t not in j:
                    return False
        return True

    return check, fulltext
