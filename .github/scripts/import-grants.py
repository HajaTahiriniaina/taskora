"""SC-IMPORT-033 : normalise des instructions GRANT en une liste triée « droit|colonne|objet ».

MariaDB regroupe dans « SHOW GRANTS » les droits de table et de colonne d'un même objet sur une
seule ligne ; la comparaison avec import-grants.sql se fait donc droit par droit. USAGE et les lignes
qui ne sont pas des GRANT (commentaires) sont ignorés ; une ligne GRANT non reconnue est une erreur.
Usage : python3 -I import-grants.py < instructions.sql
"""

import re
import sys

LINE = re.compile(r"^GRANT (?P<privs>.+?) ON (?P<obj>\S+) TO (?P<who>\S+?)(?P<rest> .*)?;?$")
PRIV = re.compile(r"\s*([A-Z][A-Z ]*[A-Z])\s*(?:\(([^)]*)\))?\s*(?:,|$)")


def atoms(text):
    out = set()
    for raw in text.splitlines():
        line = raw.strip().rstrip(";")
        if not line.startswith("GRANT "):
            continue
        match = LINE.match(line)
        if not match:
            sys.exit("GRANT non reconnu : " + line.split(" TO ")[0])
        privs, obj = match["privs"], match["obj"].replace("`", "")
        if privs == "USAGE":
            continue
        if match["who"].replace("`", "").replace("'", "") != "import@%":
            sys.exit("GRANT d'un autre compte : " + match["who"])
        if "WITH GRANT OPTION" in (match["rest"] or ""):
            out.add("GRANT OPTION||" + obj)
        position = 0
        while position < len(privs):
            priv = PRIV.match(privs, position)
            if not priv:
                sys.exit("droits non reconnus : " + privs)
            columns = (priv[2] or "").replace("`", "").split(",")
            out.update(f"{priv[1]}|{column.strip()}|{obj}" for column in columns)
            position = priv.end()
    return sorted(out)


if __name__ == "__main__":
    print("\n".join(atoms(sys.stdin.read())))
