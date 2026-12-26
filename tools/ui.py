import re, sys
def nodes(path="shots/ui.xml"):
    s = open(path, encoding="utf-8").read()
    out = []
    for tag in re.findall(r"<node\b[^>]*>", s):
        g = lambda k: (re.search(k + r'="([^"]*)"', tag) or [None, ""])[1]
        out.append({
            "cls": g("class").split(".")[-1],
            "text": g("text"),
            "bounds": [int(x) for x in re.findall(r"\d+", g("bounds"))],
            "click": g("clickable"),
        })
    return out

if __name__ == "__main__":
    for n in nodes(sys.argv[1] if len(sys.argv) > 1 else "shots/ui.xml"):
        b = n["bounds"]
        if len(b) == 4:
            print(f'{n["cls"]:<12} [{b[0]},{b[1]}][{b[2]},{b[3]}]  {n["text"]}')
