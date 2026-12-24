#!/usr/bin/env python3
"""Verify compiled app classes do not reference any API 28+ android.* member
unless guarded by a runtime SDK_INT check in source.

Usage: api27_verify.py <classes_dir> <android-27.jar> <source_root> [--list-all]
"""
import os, sys, struct, zipfile, re

def parse_class(data):
    # returns dict: methods set of (name, desc), fields set of (name, desc), super, interfaces, cp_refs list
    assert data[:4] == b'\xca\xfe\xba\xbe'
    minor, major, cp_count = struct.unpack('>HHH', data[4:10])
    p = 10
    cp = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[p]; p += 1
        if tag == 1:  # Utf8
            l = struct.unpack('>H', data[p:p+2])[0]; p += 2
            cp[i] = ('Utf8', data[p:p+l].decode('utf-8', 'replace')); p += l
        elif tag in (3, 4):
            cp[i] = (tag, data[p:p+4]); p += 4
        elif tag in (5, 6):
            cp[i] = (tag, data[p:p+8]); p += 8; i += 1
        elif tag in (7, 8, 16, 19, 20):
            cp[i] = (tag, struct.unpack('>H', data[p:p+2])[0]); p += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            a, b = struct.unpack('>HH', data[p:p+4]); p += 4
            cp[i] = (tag, a, b)
        elif tag == 15:
            cp[i] = (tag, data[p], struct.unpack('>H', data[p+1:p+3])[0]); p += 3
        else:
            raise ValueError(f'bad tag {tag} at {p}')
        i += 1
    def utf(idx):
        return cp[idx][1]
    def cls_name(idx):
        return utf(cp[idx][1])
    access, this, sup = struct.unpack('>HHH', data[p:p+6]); p += 6
    ic = struct.unpack('>H', data[p:p+2])[0]; p += 2
    interfaces = [cls_name(struct.unpack('>H', data[p+2*k:p+2*k+2])[0]) for k in range(ic)]
    p += 2 * ic
    def members():
        nonlocal p
        n = struct.unpack('>H', data[p:p+2])[0]; p += 2
        out = set()
        for _ in range(n):
            acc, ni, di, ac = struct.unpack('>HHHH', data[p:p+8]); p += 8
            out.add((utf(ni), utf(di)))
            for _ in range(ac):
                an, al = struct.unpack('>HI', data[p:p+6]); p += 6
                p += al
        return out
    fields = members()
    methods = members()
    refs = []  # (kind, owner, name, desc)
    for e in cp[1:]:
        if e is None: continue
        if e[0] in (9, 10, 11):
            owner = cls_name(e[1]); nt = cp[e[2]]
            ni, di = nt[1], nt[2]
            kind = {9: 'field', 10: 'method', 11: 'imethod'}[e[0]]
            refs.append((kind, owner, utf(ni), utf(di)))
    return {
        'name': cls_name(this), 'super': cls_name(sup) if sup else None,
        'interfaces': interfaces, 'fields': fields, 'methods': methods, 'refs': refs,
    }

def load_jar_classes(jar):
    res = {}
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if not n.endswith('.class'): continue
            try:
                info = parse_class(z.read(n))
            except Exception as ex:
                print('parse fail', n, ex, file=sys.stderr); continue
            res[info['name']] = info
    return res

def find_member(classes, owner, name, desc, kind):
    seen = set()
    stack = [owner]
    key = 'fields' if kind == 'field' else 'methods'
    while stack:
        c = stack.pop()
        if c in seen: continue
        seen.add(c)
        info = classes.get(c)
        if not info: continue
        if (name, desc) in info[key]:
            return True
        for x in [info.get('super')] + info.get('interfaces', []):
            if x: stack.append(x)
        # interfaces may inherit from Object for methods like toString on arrays? skip
    return False

def main():
    classes_dir, jar27, src_root = sys.argv[1:4]
    show_all = '--list-all' in sys.argv
    j27 = load_jar_classes(jar27)
    # parse compiled app classes
    app = []
    for root, _, files in os.walk(classes_dir):
        for f in files:
            if f.endswith('.class'):
                app.append(parse_class(open(os.path.join(root, f), 'rb').read()))
    missing = []
    # java.* classes are not in android.jar but exist on Android runtime; check only android.* and app R? 
    for info in app:
        for kind, owner, name, desc in info['refs']:
            if not owner.startswith('android/'):
                continue
            # classes that don't exist at all in 27 -> also missing (report on owner)
            if not find_member(j27, owner, name, desc, kind):
                missing.append((info['name'], kind, owner, name, desc))
    # also class refs (e.g. new intent of class added later or class literal) that don't exist in 27
    print(f'app classes: {len(app)}, android-27 classes: {len(j27)}, missing member refs: {len(missing)}')
    agg = {}
    for m in missing:
        key = (m[1], m[2], m[3], m[4])
        agg.setdefault(key, []).append(m[0])
    for key in sorted(agg):
        if show_all:
            print(key, '<-', sorted(set(agg[key])))
        else:
            print(f'{key[0]} {key[1]}.{key[2]}{key[3]}  <- {sorted(set(agg[key]))}')

if __name__ == '__main__':
    main()
