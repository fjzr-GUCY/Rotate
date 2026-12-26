package com.still.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * A small Python, for effect scripts.
 *
 * <p>A real CPython would mean shipping a cross-compiled interpreter and its runtime for
 * every ABI, which this hand-built APK has no room for. What an effect actually needs is
 * arithmetic, a couple of statements and the maths library, so this is that subset,
 * written as a lexer, a recursive-descent parser and a tree-walking evaluator:
 *
 * <pre>
 *   a = 2            if / elif / else      while i &lt; n:
 *   def tick(t):     for i in range(4):    return x, y
 *   lists, lists as tuples, indexing, .append
 * </pre>
 *
 * <p>No imports, no classes, no exceptions: every name an object could reach outside the
 * interpreter simply is not there. Execution is bounded by an instruction budget, so a
 * runaway loop costs a frame rather than the device.
 */
final class MiniPy {

    private MiniPy() {
    }

    /* ------------------------------------------------------------------ */
    /* errors                                                              */
    /* ------------------------------------------------------------------ */

    static final class PyError extends RuntimeException {
        PyError(String m) {
            super(m);
        }
    }

    static PyError err(String m) {
        return new PyError(m);
    }

    /* ------------------------------------------------------------------ */
    /* lexer                                                               */
    /* ------------------------------------------------------------------ */

    private static final int TK_NAME = 1, TK_NUM = 2, TK_STR = 3, TK_OP = 4,
            TK_NL = 5, TK_INDENT = 6, TK_DEDENT = 7, TK_EOF = 8;

    static final class Tok {
        final int kind;
        final String s;
        final double n;
        final int line;

        Tok(int kind, String s, double n, int line) {
            this.kind = kind;
            this.s = s;
            this.n = n;
            this.line = line;
        }
    }

    private static final class Lexer {
        private final String src;
        private int i, line = 1;
        private int depth;                 // brackets open: newlines there are not lines
        private final ArrayList<Tok> out = new ArrayList<>();
        private final ArrayList<Integer> indents = new ArrayList<>();

        Lexer(String src) {
            this.src = src;
        }

        private char at(int k) {
            return k < src.length() ? src.charAt(k) : '\0';
        }

        ArrayList<Tok> run() {
            indents.add(0);
            boolean lineStart = true;
            while (i < src.length()) {
                if (lineStart && depth == 0) {
                    int col = 0;
                    while (i < src.length()) {
                        char c = src.charAt(i);
                        if (c == ' ') {
                            col++;
                            i++;
                        } else if (c == '\t') {
                            col += 4;
                            i++;
                        } else {
                            break;
                        }
                    }
                    if (i >= src.length()) break;
                    char c = src.charAt(i);
                    if (c == '\n' || c == '\r' || c == '#') {
                        // blank or comment-only: no INDENT for it, just move on
                        toEndOfLine();
                        lineStart = true;
                        continue;
                    }
                    int top = indents.get(indents.size() - 1);
                    if (col > top) {
                        indents.add(col);
                        out.add(new Tok(TK_INDENT, "", 0, line));
                    } else if (col < top) {
                        while (indents.size() > 1 && col < indents.get(indents.size() - 1)) {
                            indents.remove(indents.size() - 1);
                            out.add(new Tok(TK_DEDENT, "", 0, line));
                        }
                        if (col != indents.get(indents.size() - 1)) {
                            throw err("第 " + line + " 行：缩进不一致");
                        }
                    }
                    lineStart = false;
                    continue;
                }

                char c = src.charAt(i);
                if (c == '\n' || c == '\r') {
                    newline();
                    if (depth == 0) emitNL();
                    lineStart = true;
                    continue;
                }
                if (c == ' ' || c == '\t') {
                    i++;
                    continue;
                }
                if (c == '#') {
                    // a comment eats its own line break, so the next line starts here
                    toEndOfLine();
                    lineStart = true;
                    continue;
                }
                if (c == '_' || Character.isLetter(c)) {
                    int s = i;
                    while (i < src.length()) {
                        char d = src.charAt(i);
                        if (d == '_' || Character.isLetterOrDigit(d)) i++;
                        else break;
                    }
                    out.add(new Tok(TK_NAME, src.substring(s, i), 0, line));
                    continue;
                }
                if (Character.isDigit(c) || (c == '.' && Character.isDigit(at(i + 1)))) {
                    int s = i;
                    boolean dot = false;
                    while (i < src.length()) {
                        char d = src.charAt(i);
                        if (Character.isDigit(d)) {
                            i++;
                        } else if (d == '.' && !dot) {
                            dot = true;
                            i++;
                        } else if (d == 'e' || d == 'E') {
                            i++;
                            if (at(i) == '+' || at(i) == '-') i++;
                        } else {
                            break;
                        }
                    }
                    out.add(new Tok(TK_NUM, src.substring(s, i),
                            Double.parseDouble(src.substring(s, i)), line));
                    continue;
                }
                if (c == '"' || c == '\'') {
                    char q = c;
                    i++;
                    StringBuilder b = new StringBuilder();
                    while (i < src.length()) {
                        char d = src.charAt(i);
                        if (d == q) {
                            i++;
                            break;
                        }
                        if (d == '\\' && i + 1 < src.length()) {
                            i++;
                            char e = src.charAt(i);
                            if (e == 'n') b.append('\n');
                            else if (e == 't') b.append('\t');
                            else if (e == 'r') b.append('\r');
                            else b.append(e);
                            i++;
                            continue;
                        }
                        if (d == '\n') throw err("第 " + line + " 行：字符串没有收尾");
                        b.append(d);
                        i++;
                    }
                    out.add(new Tok(TK_STR, b.toString(), 0, line));
                    continue;
                }
                String two = i + 1 < src.length() ? src.substring(i, i + 2) : "";
                if (two.equals("**") || two.equals("//") || two.equals("<=")
                        || two.equals(">=") || two.equals("==") || two.equals("!=")) {
                    out.add(new Tok(TK_OP, two, 0, line));
                    i += 2;
                    if (two.equals("//") || two.equals("**")) {
                        // deliberate: only these two take part in bracket counting
                    }
                    continue;
                }
                if ("+-*/%()[],:.=<>".indexOf(c) >= 0) {
                    if (c == '(' || c == '[') depth++;
                    if (c == ')' || c == ']') depth = Math.max(0, depth - 1);
                    out.add(new Tok(TK_OP, String.valueOf(c), 0, line));
                    i++;
                    continue;
                }
                throw err("第 " + line + " 行：不认识的字符 " + c);
            }
            while (indents.size() > 1) {
                indents.remove(indents.size() - 1);
                out.add(new Tok(TK_DEDENT, "", 0, line));
            }
            out.add(new Tok(TK_EOF, "", 0, line));
            return out;
        }

        /** Consumes a line break, so a blank line can never be revisited. */
        private void newline() {
            if (i < src.length() && src.charAt(i) == '\r') {
                i++;
                if (i < src.length() && src.charAt(i) == '\n') i++;
            } else if (i < src.length() && src.charAt(i) == '\n') {
                i++;
            }
            line++;
        }

        /** Runs to the end of the line and over its break. */
        private void toEndOfLine() {
            while (i < src.length() && src.charAt(i) != '\n' && src.charAt(i) != '\r') i++;
            newline();
        }

        private void emitNL() {
            if (out.isEmpty()) return;
            int k = out.size() - 1;
            if (out.get(k).kind == TK_NL || out.get(k).kind == TK_INDENT) return;
            out.add(new Tok(TK_NL, "", 0, line));
        }
    }

    /* ------------------------------------------------------------------ */
    /* syntax tree                                                         */
    /* ------------------------------------------------------------------ */

    private static final int N_NUM = 1, N_STR = 2, N_NAME = 3, N_BOOL = 4, N_NONE = 5,
            N_LIST = 6, N_TUPLE = 7, N_BIN = 8, N_UNARY = 9, N_NOT = 10, N_AND = 11,
            N_OR = 12, N_CMP = 13, N_CALL = 14, N_INDEX = 15, N_ATTR = 16, N_IFEXP = 17,
            S_EXPR = 20, S_ASSIGN = 21, S_AUG = 22, S_IF = 23, S_WHILE = 24, S_FOR = 25,
            S_DEF = 26, S_RETURN = 27, S_BREAK = 28, S_CONTINUE = 29, S_PASS = 30,
            S_GLOBAL = 31, S_BLOCK = 32;

    static final class Node {
        final int op;
        Object val;
        Node a, b, c;
        final ArrayList<Node> kids = new ArrayList<>(2);
        final ArrayList<String> names = new ArrayList<>(2);
        final ArrayList<String> globals = new ArrayList<>(2);   // declared "global x"

        Node(int op) {
            this.op = op;
        }
    }

    /* ------------------------------------------------------------------ */
    /* parser                                                              */
    /* ------------------------------------------------------------------ */

    private static final class Parser {
        private final ArrayList<Tok> t;
        private int p;

        Parser(ArrayList<Tok> t) {
            this.t = t;
        }

        private Tok cur() {
            return t.get(p);
        }

        private void adv() {
            if (p < t.size() - 1) p++;
        }

        private boolean op(String s) {
            Tok k = cur();
            return k.kind == TK_OP && k.s.equals(s);
        }

        private boolean name(String s) {
            Tok k = cur();
            return k.kind == TK_NAME && k.s.equals(s);
        }

        private void wantOp(String s) {
            if (!op(s)) throw err("第 " + cur().line + " 行：这里需要 " + s);
            adv();
        }

        private String wantName() {
            if (cur().kind != TK_NAME) throw err("第 " + cur().line + " 行：这里需要名字");
            String s = cur().s;
            adv();
            return s;
        }

        private void nl() {
            while (cur().kind == TK_NL) adv();
        }

        Node file() {
            Node block = new Node(S_BLOCK);
            nl();
            while (cur().kind != TK_EOF) {
                if (cur().kind == TK_DEDENT) {
                    adv();
                    nl();
                    continue;
                }
                block.kids.add(statement());
                nl();
            }
            return block;
        }

        private Node block() {
            Node b = new Node(S_BLOCK);
            nl();                     // the line break after the colon comes first
            if (cur().kind == TK_INDENT) {
                adv();
                nl();
                while (cur().kind != TK_DEDENT && cur().kind != TK_EOF) {
                    b.kids.add(statement());
                    nl();
                }
                if (cur().kind == TK_DEDENT) adv();
            } else {
                // a one-line body: "if moving: x = 1"
                b.kids.add(simple());
            }
            if (b.kids.isEmpty()) b.kids.add(new Node(S_PASS));
            return b;
        }

        private Node statement() {
            if (name("if")) return ifStmt();
            if (name("while")) return whileStmt();
            if (name("for")) return forStmt();
            if (name("def")) return defStmt();
            if (name("return")) {
                adv();
                Node n = new Node(S_RETURN);
                if (cur().kind != TK_NL && cur().kind != TK_EOF && cur().kind != TK_DEDENT) {
                    n.a = exprList();
                }
                return n;
            }
            if (name("break")) {
                adv();
                return new Node(S_BREAK);
            }
            if (name("continue")) {
                adv();
                return new Node(S_CONTINUE);
            }
            if (name("pass")) {
                adv();
                return new Node(S_PASS);
            }
            if (name("global")) {
                adv();
                Node n = new Node(S_GLOBAL);
                n.names.add(wantName());
                while (op(",")) {
                    adv();
                    n.names.add(wantName());
                }
                return n;
            }
            if (name("elif") || name("else")) {
                throw err("第 " + cur().line + " 行：" + cur().s + " 前面没有对应的 if");
            }
            if (name("import") || name("from")) {
                throw err("脚本不能用 import：请使用内置的 sin/cos/noise 等函数");
            }
            if (name("class")) throw err("脚本不支持 class");
            if (name("try") || name("except")) throw err("脚本不支持 try/except");
            return simple();
        }

        private Node ifStmt() {
            adv();                                  // if
            Node n = new Node(S_IF);
            n.kids.add(expr());
            wantOp(":");
            n.kids.add(block());
            nl();
            if (name("elif")) {
                Node inner = new Node(S_BLOCK);
                inner.kids.add(ifStmt());
                n.kids.add(inner);
                return n;
            }
            if (name("else")) {
                adv();
                wantOp(":");
                n.kids.add(block());
            }
            return n;
        }

        private Node whileStmt() {
            adv();
            Node n = new Node(S_WHILE);
            n.kids.add(expr());
            wantOp(":");
            n.kids.add(block());
            nl();
            if (name("else")) {                     // parsed, then treated as "after the loop"
                adv();
                wantOp(":");
                n.kids.add(block());
            }
            return n;
        }

        private Node forStmt() {
            adv();
            Node n = new Node(S_FOR);
            n.names.add(wantName());
            if (!name("in")) throw err("for 后面要有 in");
            adv();
            n.kids.add(expr());
            wantOp(":");
            n.kids.add(block());
            nl();
            if (name("else")) {
                adv();
                wantOp(":");
                n.kids.add(block());
            }
            return n;
        }

        private Node defStmt() {
            adv();
            Node n = new Node(S_DEF);
            n.names.add(wantName());
            ArrayList<Node> defaults = new ArrayList<>();
            wantOp("(");
            while (!op(")")) {
                String pn = wantName();
                n.names.add(pn);
                Node d = null;
                if (op("=")) {                      // default value
                    adv();
                    d = expr();
                }
                defaults.add(d);
                if (op(",")) adv();
                else break;
            }
            wantOp(")");
            wantOp(":");
            Node body = block();
            n.kids.addAll(defaults);                // one slot per parameter, null = required
            n.kids.add(body);                       // the body always sits last
            return n;
        }

        /**
         * One statement: an assignment, an augmented assignment, or an expression.
         *
         * <p>The target is parsed on its own first — a name, or a name with subscripts
         * and fields. Parsing the whole expression first would eat the {@code +} of
         * {@code x += 1} as a binary operator and then trip over the {@code =}.
         */
        private Node simple() {
            int mark = p;
            if (cur().kind == TK_NAME) {
                Node target = postfix();
                String aug = null;
                Tok k = cur();
                if (k.kind == TK_OP && nextIs("=")
                        && (k.s.equals("+") || k.s.equals("-")
                        || k.s.equals("*") || k.s.equals("/"))) {
                    aug = k.s;
                }
                if (aug != null) {
                    adv();                    // the operator
                    adv();                    // the '='
                    Node n = new Node(S_AUG);
                    n.a = target;
                    n.b = exprList();
                    n.val = aug;
                    return n;
                }
                if (op("=")) {
                    adv();
                    Node n = new Node(S_ASSIGN);
                    n.kids.add(target);
                    n.kids.add(exprList());
                    return n;
                }
                p = mark;                     // a plain expression after all
            }

            Node left = exprList();
            if (op("=")) {
                adv();
                Node n = new Node(S_ASSIGN);
                n.kids.add(left);
                n.kids.add(exprList());
                checkTarget(left);
                return n;
            }
            Node n = new Node(S_EXPR);
            n.a = left;
            return n;
        }

        private boolean nextIs(String s) {
            if (p + 1 >= t.size()) return false;
            Tok k = t.get(p + 1);
            return k.kind == TK_OP && k.s.equals(s);
        }

        private void checkTarget(Node n) {
            if (n.op == N_NAME || n.op == N_INDEX || n.op == N_ATTR) return;
            throw err("这里不能赋值");
        }

        private Node exprList() {
            Node first = expr();
            if (!op(",")) return first;
            Node tuple = new Node(N_TUPLE);
            tuple.kids.add(first);
            while (op(",")) {
                adv();
                if (cur().kind == TK_NL || cur().kind == TK_EOF || cur().kind == TK_DEDENT
                        || op(")") || op("]") || op(":")) break;
                tuple.kids.add(expr());
            }
            return tuple;
        }

        /* ---- expressions, loosest first ---- */

        private Node expr() {
            Node t = orExpr();
            if (name("if")) {
                adv();
                Node cond = orExpr();
                if (!name("else")) throw err("条件表达式缺少 else");
                adv();
                Node n = new Node(N_IFEXP);
                n.a = t;
                n.b = cond;
                n.c = expr();
                return n;
            }
            return t;
        }

        private Node orExpr() {
            Node l = andExpr();
            while (name("or")) {
                adv();
                Node n = new Node(N_OR);
                n.a = l;
                n.b = andExpr();
                l = n;
            }
            return l;
        }

        private Node andExpr() {
            Node l = notExpr();
            while (name("and")) {
                adv();
                Node n = new Node(N_AND);
                n.a = l;
                n.b = notExpr();
                l = n;
            }
            return l;
        }

        private Node notExpr() {
            if (name("not")) {
                adv();
                Node n = new Node(N_NOT);
                n.a = notExpr();
                return n;
            }
            return cmpExpr();
        }

        private Node cmpExpr() {
            Node l = addExpr();
            Node n = null;
            while (true) {
                String o = null;
                Tok k = cur();
                if (k.kind == TK_OP) {
                    if (k.s.equals("<") || k.s.equals(">") || k.s.equals("<=")
                            || k.s.equals(">=") || k.s.equals("==") || k.s.equals("!=")) o = k.s;
                }
                if (o == null && name("in")) o = "in";
                if (o == null && name("not")) {
                    if (p + 1 < t.size() && t.get(p + 1).kind == TK_NAME
                            && t.get(p + 1).s.equals("in")) {
                        adv();
                        o = "not in";
                    }
                }
                if (o == null) break;
                adv();
                if (o.equals("not in")) adv();
                if (n == null) {
                    n = new Node(N_CMP);
                    n.kids.add(l);
                }
                n.names.add(o);
                n.kids.add(addExpr());
                l = n;
            }
            return n == null ? l : n;
        }

        private Node addExpr() {
            Node l = mulExpr();
            while (op("+") || op("-")) {
                String o = cur().s;
                adv();
                Node n = new Node(N_BIN);
                n.val = o;
                n.a = l;
                n.b = mulExpr();
                l = n;
            }
            return l;
        }

        private Node mulExpr() {
            Node l = unary();
            while (op("*") || op("/") || op("//") || op("%")) {
                String o = cur().s;
                adv();
                Node n = new Node(N_BIN);
                n.val = o;
                n.a = l;
                n.b = unary();
                l = n;
            }
            return l;
        }

        private Node unary() {
            if (op("-") || op("+")) {
                String o = cur().s;
                adv();
                Node n = new Node(N_UNARY);
                n.val = o;
                n.a = unary();
                return n;
            }
            return power();
        }

        private Node power() {
            Node l = postfix();
            if (op("**")) {
                adv();
                Node n = new Node(N_BIN);
                n.val = "**";
                n.a = l;
                n.b = unary();
                return n;
            }
            return l;
        }

        private Node postfix() {
            Node l = atom();
            while (true) {
                if (op("(")) {
                    adv();
                    Node n = new Node(N_CALL);
                    n.a = l;
                    while (!op(")")) {
                        String kw = null;
                        if (cur().kind == TK_NAME && nextIs("=")) {
                            kw = cur().s;                 // f(x, k=2)
                            adv();
                            adv();
                        }
                        n.names.add(kw);
                        n.kids.add(expr());
                        if (op(",")) adv();
                        else break;
                    }
                    wantOp(")");
                    l = n;
                } else if (op("[")) {
                    adv();
                    Node n = new Node(N_INDEX);
                    n.a = l;
                    n.b = expr();
                    wantOp("]");
                    l = n;
                } else if (op(".")) {
                    adv();
                    Node n = new Node(N_ATTR);
                    n.a = l;
                    n.val = wantName();
                    l = n;
                } else {
                    return l;
                }
            }
        }

        private Node atom() {
            Tok k = cur();
            if (k.kind == TK_NUM) {
                adv();
                Node n = new Node(N_NUM);
                n.val = k.n;
                return n;
            }
            if (k.kind == TK_STR) {
                adv();
                Node n = new Node(N_STR);
                n.val = k.s;
                return n;
            }
            if (k.kind == TK_NAME) {
                adv();
                if (k.s.equals("True") || k.s.equals("False")) {
                    Node n = new Node(N_BOOL);
                    n.val = k.s.equals("True") ? Boolean.TRUE : Boolean.FALSE;
                    return n;
                }
                if (k.s.equals("None")) return new Node(N_NONE);
                Node n = new Node(N_NAME);
                n.val = k.s;
                return n;
            }
            if (op("(")) {
                adv();
                if (op(")")) {
                    adv();
                    Node n = new Node(N_TUPLE);
                    return n;
                }
                Node inner = exprList();
                wantOp(")");
                return inner;
            }
            if (op("[")) {
                adv();
                Node n = new Node(N_LIST);
                while (!op("]")) {
                    n.kids.add(expr());
                    if (op(",")) adv();
                    else break;
                }
                wantOp("]");
                return n;
            }
            throw err("第 " + k.line + " 行：这里少了一个值");
        }
    }

    /* ------------------------------------------------------------------ */
    /* values                                                              */
    /* ------------------------------------------------------------------ */

    abstract static class Callable {
        abstract Object call(List<Object> args);
    }

    static final class Builtin extends Callable {
        final String name;
        final int min, max;
        final Fn fn;

        Builtin(String name, int min, int max, Fn fn) {
            this.name = name;
            this.min = Math.max(0, min);
            this.max = max < 0 ? Integer.MAX_VALUE : max;
            this.fn = fn;
        }

        @Override
        Object call(List<Object> args) {
            if (args.size() < min || args.size() > max) {
                throw err(name + "() 的参数个数不对");
            }
            return fn.apply(args);
        }
    }

    interface Fn {
        Object apply(List<Object> a);
    }

    static final class Func extends Callable {
        String name;
        final ArrayList<String> params = new ArrayList<>();
        final ArrayList<Node> defaults = new ArrayList<>();
        Node body;
        final ArrayList<String> globals = new ArrayList<>();
        Instance home;

        @Override
        Object call(List<Object> args) {
            return home.invokeKw(this, args, new HashMap<String, Object>());
        }
    }

    /** A namespace such as {@code math}: a bag of functions with a dot in front. */
    static final class Module {
        final HashMap<String, Object> members = new HashMap<>();
    }

    static final class Return extends RuntimeException {
        final Object value;

        Return(Object v) {
            super(null, null, false, false);
            value = v;
        }
    }

    static final class Break extends RuntimeException {
        Break() {
            super(null, null, false, false);
        }
    }

    static final class Continue extends RuntimeException {
        Continue() {
            super(null, null, false, false);
        }
    }

    /* ------------------------------------------------------------------ */
    /* program                                                             */
    /* ------------------------------------------------------------------ */

    static final class Program {
        Node file;
        final HashMap<String, Object> builtins = new HashMap<>();
        Instance in;

        boolean hasFunction(String name) {
            Object v = in == null ? null : in.g.get(name);
            return v instanceof Func;
        }
    }

    /* ------------------------------------------------------------------ */
    /* instance: one run of one program                                    */
    /* ------------------------------------------------------------------ */

    static final class Instance {
        final Program p;
        final HashMap<String, Object> g = new HashMap<>();
        private int budget;
        final StringBuilder log = new StringBuilder();
        private int depth;

        Instance(Program p) {
            this.p = p;
            g.putAll(p.builtins);
            p.in = this;
        }

        void runModule() {
            budget = 2_000_000;
            try {
                exec(p.file, null, null);
            } catch (Return r) {
                // a return at module level simply ends it
            }
        }

        /* ---- public entry points ---- */

        void set(String name, Object v) {
            g.put(name, v);
        }

        /** Runs {@code init()} once, if the script has one. */
        void callInit() {
            Object f = g.get("init");
            if (f instanceof Callable) {
                List<Object> none = new ArrayList<>(0);
                budget = 400_000;
                ((Callable) f).call(none);
            }
        }

        /** Calls {@code tick(t, dt)} and hands back whatever it returned. */
        Object callTick(double t, double dt) {
            Object f = g.get("tick");
            if (!(f instanceof Callable)) throw err("脚本里没有 def tick(t, dt)");
            ArrayList<Object> args = new ArrayList<>(2);
            args.add(t);
            args.add(dt);
            budget = 220_000;
            return ((Callable) f).call(args);
        }

        Object invoke(Func f, List<Object> args) {
            return invokeKw(f, args, new HashMap<String, Object>());
        }

        /** Compiles the defaults of a function and runs its body. */
        Object invokeKw(Func f, List<Object> args, HashMap<String, Object> kws) {
            if (args.size() > f.params.size()) throw err(f.name + "() 的参数太多");
            HashMap<String, Object> locals = new HashMap<>();
            for (int i = 0; i < args.size(); i++) locals.put(f.params.get(i), args.get(i));
            for (java.util.Map.Entry<String, Object> e : kws.entrySet()) {
                if (!f.params.contains(e.getKey())) {
                    throw err(f.name + "() 没有参数 " + e.getKey());
                }
                if (locals.containsKey(e.getKey())) {
                    throw err(f.name + "() 的 " + e.getKey() + " 给了两次");
                }
                locals.put(e.getKey(), e.getValue());
            }
            for (int i = 0; i < f.params.size(); i++) {
                String pn = f.params.get(i);
                if (locals.containsKey(pn)) continue;
                Node d = i < f.defaults.size() ? f.defaults.get(i) : null;
                if (d == null) throw err(f.name + "() 少了参数 " + pn);
                locals.put(pn, eval(d, null, f));
            }
            if (++depth > 24) {
                depth--;
                throw err("递归太深");
            }
            try {
                exec(f.body, locals, f);
            } catch (Return r) {
                return r.value;
            } finally {
                depth--;
            }
            return null;
        }

        void note(String line) {
            log.append(line).append('\n');
            if (log.length() > 4000) log.delete(0, log.length() - 4000);
        }

        private void spend() {
            if (--budget < 0) throw err("脚本跑得太久（可能有死循环）");
        }

        /* ---- statements ---- */

        private void exec(Node n, HashMap<String, Object> locals, Func fn) {
            spend();
            switch (n.op) {
                case S_BLOCK:
                    for (int i = 0; i < n.kids.size(); i++) exec(n.kids.get(i), locals, fn);
                    return;
                case S_EXPR:
                    eval(n.a, locals, fn);
                    return;
                case S_ASSIGN: {
                    Object v = eval(n.kids.get(1), locals, fn);
                    assign(n.kids.get(0), v, locals, fn);
                    return;
                }
                case S_AUG: {
                    Object old = eval(n.a, locals, fn);
                    Object step = eval(n.b, locals, fn);
                    assign(n.a, arith((String) n.val, old, step), locals, fn);
                    return;
                }
                case S_IF: {
                    if (truth(eval(n.kids.get(0), locals, fn))) {
                        exec(n.kids.get(1), locals, fn);
                    } else if (n.kids.size() > 2) {
                        exec(n.kids.get(2), locals, fn);
                    }
                    return;
                }
                case S_WHILE: {
                    while (truth(eval(n.kids.get(0), locals, fn))) {
                        spend();
                        try {
                            exec(n.kids.get(1), locals, fn);
                        } catch (Break b) {
                            break;
                        } catch (Continue c) {
                            continue;
                        }
                    }
                    return;
                }
                case S_FOR: {
                    Object it = eval(n.kids.get(0), locals, fn);
                    List<Object> seq = sequence(it);
                    String var = n.names.get(0);
                    for (int i = 0; i < seq.size(); i++) {
                        spend();
                        store(var, seq.get(i), locals, fn);
                        try {
                            exec(n.kids.get(1), locals, fn);
                        } catch (Break b) {
                            break;
                        } catch (Continue c) {
                            continue;
                        }
                    }
                    return;
                }
                case S_DEF: {
                    Func f = new Func();
                    f.name = n.names.get(0);
                    for (int i = 1; i < n.names.size(); i++) f.params.add(n.names.get(i));
                    for (int i = 0; i < f.params.size(); i++) {
                        f.defaults.add(i < n.kids.size() - 1 ? n.kids.get(i) : null);
                    }
                    f.body = n.kids.get(n.kids.size() - 1);
                    f.globals.addAll(n.globals);
                    f.home = this;
                    store(f.name, f, locals, fn);
                    return;
                }
                case S_GLOBAL:
                    // recorded on the function when it is defined; nothing to do at run time
                    return;
                case S_RETURN:
                    throw new Return(n.a == null ? null : eval(n.a, locals, fn));
                case S_BREAK:
                    throw new Break();
                case S_CONTINUE:
                    throw new Continue();
                case S_PASS:
                default:
            }
        }

        private void assign(Node target, Object v, HashMap<String, Object> locals, Func fn) {
            if (target.op == N_NAME) {
                store((String) target.val, v, locals, fn);
            } else if (target.op == N_INDEX) {
                Object obj = eval(target.a, locals, fn);
                Object key = eval(target.b, locals, fn);
                if (obj instanceof ArrayList) {
                    @SuppressWarnings("unchecked")
                    ArrayList<Object> list = (ArrayList<Object>) obj;
                    int i = position(key, list.size(), true);
                    while (list.size() <= i) list.add(null);
                    list.set(i, v);
                } else {
                    throw err("这个值不能按下标赋值");
                }
            } else {
                throw err("这里不能赋值");
            }
        }

        private void store(String name, Object v, HashMap<String, Object> locals, Func fn) {
            if (fn != null && !fn.globals.contains(name) && locals != null) {
                locals.put(name, v);
            } else {
                g.put(name, v);
            }
        }

        /* ---- expressions ---- */

        private Object eval(Node n, HashMap<String, Object> locals, Func fn) {
            spend();
            switch (n.op) {
                case N_NUM:
                case N_STR:
                case N_BOOL:
                    return n.val;
                case N_NONE:
                    return null;
                case N_NAME:
                    return load((String) n.val, locals, fn);
                case N_LIST:
                case N_TUPLE: {
                    ArrayList<Object> out = new ArrayList<>(n.kids.size());
                    for (int i = 0; i < n.kids.size(); i++) out.add(eval(n.kids.get(i), locals, fn));
                    return out;
                }
                case N_BIN: {
                    Object l = eval(n.a, locals, fn);
                    Object r = eval(n.b, locals, fn);
                    return arith((String) n.val, l, r);
                }
                case N_UNARY: {
                    Object v = eval(n.a, locals, fn);
                    double d = number(v);
                    return "-".equals(n.val) ? (Object) (-d) : (Object) d;
                }
                case N_NOT:
                    return !truth(eval(n.a, locals, fn));
                case N_AND: {
                    Object l = eval(n.a, locals, fn);
                    return truth(l) ? eval(n.b, locals, fn) : l;
                }
                case N_OR: {
                    Object l = eval(n.a, locals, fn);
                    return truth(l) ? l : eval(n.b, locals, fn);
                }
                case N_CMP: {
                    Object left = eval(n.kids.get(0), locals, fn);
                    for (int i = 0; i < n.names.size(); i++) {
                        Object right = eval(n.kids.get(i + 1), locals, fn);
                        if (!compare(n.names.get(i), left, right)) return Boolean.FALSE;
                        left = right;
                    }
                    return Boolean.TRUE;
                }
                case N_IFEXP:
                    return truth(eval(n.b, locals, fn)) ? eval(n.a, locals, fn)
                            : eval(n.c, locals, fn);
                case N_ATTR: {
                    Object obj = eval(n.a, locals, fn);
                    String field = (String) n.val;
                    if (obj instanceof Module) {
                        Object v = ((Module) obj).members.get(field);
                        if (v == null) throw err("math 里没有 " + field);
                        return v;
                    }
                    throw err("这个值没有属性 " + field);
                }
                case N_INDEX: {
                    Object obj = eval(n.a, locals, fn);
                    Object key = eval(n.b, locals, fn);
                    return index(obj, key);
                }
                case N_CALL:
                    return call(n, locals, fn);
                default:
                    throw err("看不懂这句话");
            }
        }

        private Object load(String name, HashMap<String, Object> locals, Func fn) {
            if (locals != null && locals.containsKey(name)) return locals.get(name);
            if (g.containsKey(name)) return g.get(name);
            throw err("用到了没有定义的变量 " + name);
        }

        private Object call(Node n, HashMap<String, Object> locals, Func fn) {
            Node callee = n.a;
            ArrayList<Object> args = new ArrayList<>(n.kids.size());
            HashMap<String, Object> kws = new HashMap<>();
            for (int i = 0; i < n.kids.size(); i++) {
                Object v = eval(n.kids.get(i), locals, fn);
                String kw = i < n.names.size() ? n.names.get(i) : null;
                if (kw == null) args.add(v);
                else kws.put(kw, v);
            }

            if (callee.op == N_NAME && "print".equals(callee.val)) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < args.size(); i++) {
                    if (i > 0) b.append(' ');
                    b.append(str(args.get(i)));
                }
                note(b.toString());
                return null;
            }

            if (callee.op == N_ATTR) {
                Object self = eval(callee.a, locals, fn);
                String field = (String) callee.val;
                if (self instanceof Module) {
                    Object f = ((Module) self).members.get(field);
                    if (!(f instanceof Callable)) throw err("math 里没有 " + field);
                    return invokeAny((Callable) f, args, kws);
                }
                if (!kws.isEmpty()) throw err("这个方法不接受 名字=值");
                return method(self, field, args);
            }

            Object f = eval(callee, locals, fn);
            if (!(f instanceof Callable)) throw err("这里不是一个函数");
            return invokeAny((Callable) f, args, kws);
        }

        private Object invokeAny(Callable f, List<Object> args,
                                 HashMap<String, Object> kws) {
            if (f instanceof Func) return invokeKw((Func) f, args, kws);
            if (!kws.isEmpty()) throw err("内置函数不接受 名字=值");
            return f.call(args);
        }

        private Object method(Object self, String name, List<Object> args) {
            if (self instanceof ArrayList) {
                @SuppressWarnings("unchecked")
                ArrayList<Object> list = (ArrayList<Object>) self;
                if ("append".equals(name)) {
                    if (args.size() != 1) throw err("append() 要一个参数");
                    list.add(args.get(0));
                    return null;
                }
                if ("pop".equals(name)) {
                    if (list.isEmpty()) throw err("空列表没有可 pop 的");
                    return list.remove(list.size() - 1);
                }
                if ("insert".equals(name)) {
                    int i = (int) number(args.get(1));
                    if (i < 0) i = 0;
                    if (i > list.size()) i = list.size();
                    list.add(i, args.get(0));
                    return null;
                }
                if ("clear".equals(name)) {
                    list.clear();
                    return null;
                }
                if ("indexOf".equals(name)) {
                    for (int i = 0; i < list.size(); i++) {
                        if (same(list.get(i), args.get(0))) return (double) i;
                    }
                    return -1.0;
                }
            }
            if (self instanceof String) {
                String s = (String) self;
                if ("lower".equals(name)) return s.toLowerCase();
                if ("upper".equals(name)) return s.toUpperCase();
                if ("strip".equals(name)) return s.trim();
                if ("replace".equals(name)) {
                    return s.replace((String) args.get(0), (String) args.get(1));
                }
            }
            throw err("没有这个方法 " + name);
        }

        private Object index(Object obj, Object key) {
            if (obj instanceof ArrayList) {
                @SuppressWarnings("unchecked")
                ArrayList<Object> list = (ArrayList<Object>) obj;
                if (!(key instanceof Double)) throw err("列表的下标要是整数");
                int i = (int) number(key);
                if (i < 0) i += list.size();
                if (i < 0 || i >= list.size()) throw err("列表下标越界");
                return list.get(i);
            }
            if (obj instanceof String) {
                String s = (String) obj;
                int i = (int) number(key);
                if (i < 0) i += s.length();
                if (i < 0 || i >= s.length()) throw err("字符串下标越界");
                return String.valueOf(s.charAt(i));
            }
            throw err("这个值不能取下标");
        }

        private List<Object> sequence(Object it) {
            if (it instanceof ArrayList) {
                @SuppressWarnings("unchecked")
                ArrayList<Object> l = (ArrayList<Object>) it;
                return l;
            }
            if (it instanceof String) {
                String s = (String) it;
                ArrayList<Object> l = new ArrayList<>(s.length());
                for (int i = 0; i < s.length(); i++) l.add(String.valueOf(s.charAt(i)));
                return l;
            }
            throw err("这个值不能用来遍历");
        }
    }

    /* ------------------------------------------------------------------ */
    /* operators                                                           */
    /* ------------------------------------------------------------------ */

    static double number(Object o) {
        if (o instanceof Double) return (Double) o;
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        if (o == null) throw err("空的数值");
        throw err("这里需要一个数字");
    }

    static boolean truth(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Double) return ((Double) o) != 0;
        if (o instanceof String) return !((String) o).isEmpty();
        if (o instanceof ArrayList) return !((ArrayList<?>) o).isEmpty();
        return true;
    }

    static int position(Object key, int size, boolean allowAppend) {
        int i = (int) number(key);
        if (i < 0) i += size;
        if (i < 0 || (i >= size && !allowAppend)) throw err("下标越界");
        return i;
    }

    private static Object arith(String op, Object l, Object r) {
        if ("+".equals(op) && (l instanceof String || r instanceof String)) {
            return str(l) + str(r);
        }
        if ("+".equals(op) && l instanceof ArrayList && r instanceof ArrayList) {
            ArrayList<Object> out = new ArrayList<>((ArrayList<?>) l);
            out.addAll((ArrayList<?>) r);
            return out;
        }
        if ("*".equals(op) && l instanceof String && r instanceof Double) {
            StringBuilder b = new StringBuilder();
            int n = (int) number(r);
            for (int i = 0; i < n; i++) b.append((String) l);
            return b.toString();
        }
        double a = number(l), b = number(r);
        if ("+".equals(op)) return a + b;
        if ("-".equals(op)) return a - b;
        if ("*".equals(op)) return a * b;
        if ("/".equals(op)) {
            if (b == 0) throw err("除以零");
            return a / b;
        }
        if ("//".equals(op)) {
            if (b == 0) throw err("除以零");
            return Math.floor(a / b);
        }
        if ("%".equals(op)) {
            if (b == 0) throw err("除以零");
            double m = a - b * Math.floor(a / b);
            return m;
        }
        if ("**".equals(op)) return Math.pow(a, b);
        throw err("不认识的运算符 " + op);
    }

    private static boolean compare(String op, Object l, Object r) {
        if ("in".equals(op) || "not in".equals(op)) {
            boolean found = false;
            if (r instanceof ArrayList) found = ((ArrayList<?>) r).contains(l);
            else if (r instanceof String && l instanceof String) found = ((String) r).contains((String) l);
            return "in".equals(op) == found;
        }
        if ("==".equals(op)) return same(l, r);
        if ("!=".equals(op)) return !same(l, r);
        double a, b;
        if (l instanceof String && r instanceof String) {
            int c = ((String) l).compareTo((String) r);
            if ("<".equals(op)) return c < 0;
            if (">".equals(op)) return c > 0;
            if ("<=".equals(op)) return c <= 0;
            return c >= 0;
        }
        a = number(l);
        b = number(r);
        if ("<".equals(op)) return a < b;
        if (">".equals(op)) return a > b;
        if ("<=".equals(op)) return a <= b;
        return a >= b;
    }

    private static boolean same(Object l, Object r) {
        if (l == null || r == null) return l == r;
        if (l instanceof Double && r instanceof Double) {
            return ((Double) l).doubleValue() == ((Double) r).doubleValue();
        }
        if (l instanceof ArrayList && r instanceof ArrayList) {
            ArrayList<?> a = (ArrayList<?>) l, b = (ArrayList<?>) r;
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!same(a.get(i), b.get(i))) return false;
            return true;
        }
        return l.equals(r);
    }

    static String str(Object o) {
        if (o == null) return "None";
        if (o instanceof Boolean) return ((Boolean) o) ? "True" : "False";
        if (o instanceof Double) {
            double d = (Double) o;
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            return String.valueOf(Math.round(d * 1e6) / 1e6);
        }
        if (o instanceof ArrayList) {
            StringBuilder b = new StringBuilder("[");
            ArrayList<?> l = (ArrayList<?>) o;
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) b.append(", ");
                b.append(str(l.get(i)));
            }
            return b.append(']').toString();
        }
        return String.valueOf(o);
    }

    /* ------------------------------------------------------------------ */
    /* builtins                                                            */
    /* ------------------------------------------------------------------ */

    private static final java.util.Random RANDOM = new java.util.Random();

    private static void put(HashMap<String, Object> g, String name, int min, int max, Fn fn) {
        g.put(name, new Builtin(name, min, max, fn));
    }

    private static HashMap<String, Object> builtins() {
        HashMap<String, Object> g = new HashMap<>();
        g.put("pi", Math.PI);
        g.put("e", Math.E);
        g.put("tau", Math.PI * 2);

        put(g, "sin", 1, 1, a -> Math.sin(number(a.get(0))));
        put(g, "cos", 1, 1, a -> Math.cos(number(a.get(0))));
        put(g, "tan", 1, 1, a -> Math.tan(number(a.get(0))));
        put(g, "asin", 1, 1, a -> Math.asin(number(a.get(0))));
        put(g, "acos", 1, 1, a -> Math.acos(number(a.get(0))));
        put(g, "atan", 1, 1, a -> Math.atan(number(a.get(0))));
        put(g, "atan2", 2, 2, a -> Math.atan2(number(a.get(0)), number(a.get(1))));
        put(g, "sqrt", 1, 1, a -> Math.sqrt(Math.max(0, number(a.get(0)))));
        put(g, "exp", 1, 1, a -> Math.exp(number(a.get(0))));
        put(g, "log", 1, 1, a -> Math.log(Math.max(1e-9, number(a.get(0)))));
        put(g, "pow", 2, 2, a -> Math.pow(number(a.get(0)), number(a.get(1))));
        put(g, "hypot", 1, 2, a -> a.size() == 1
                ? Math.abs(number(a.get(0))) : Math.hypot(number(a.get(0)), number(a.get(1))));
        put(g, "floor", 1, 1, a -> Math.floor(number(a.get(0))));
        put(g, "ceil", 1, 1, a -> Math.ceil(number(a.get(0))));
        put(g, "abs", 1, 1, a -> Math.abs(number(a.get(0))));
        put(g, "sign", 1, 1, a -> Math.signum(number(a.get(0))));
        put(g, "round", 1, 2, a -> {
            double v = number(a.get(0));
            if (a.size() < 2) return (double) Math.round(v);
            double k = Math.pow(10, number(a.get(1)));
            return Math.round(v * k) / k;
        });
        put(g, "min", 1, -1, a -> {
            double m = number(a.get(0));
            for (int i = 1; i < a.size(); i++) m = Math.min(m, number(a.get(i)));
            return m;
        });
        put(g, "max", 1, -1, a -> {
            double m = number(a.get(0));
            for (int i = 1; i < a.size(); i++) m = Math.max(m, number(a.get(i)));
            return m;
        });
        put(g, "clamp", 3, 3, a -> Math.max(number(a.get(1)),
                Math.min(number(a.get(2)), number(a.get(0)))));
        put(g, "lerp", 3, 3, a -> {
            double t = number(a.get(2));
            return number(a.get(0)) + (number(a.get(1)) - number(a.get(0))) * t;
        });
        put(g, "smooth", 1, 1, a -> {
            double t = Math.max(0, Math.min(1, number(a.get(0))));
            return t * t * (3 - 2 * t);
        });
        put(g, "wrap", 2, 2, a -> {
            double v = number(a.get(0)), n = number(a.get(1));
            if (n == 0) return 0.0;
            double m = v - n * Math.floor(v / n);
            return m;
        });
        put(g, "random", 0, 0, a -> RANDOM.nextDouble());
        put(g, "rnd", 2, 2, a -> number(a.get(0))
                + RANDOM.nextDouble() * (number(a.get(1)) - number(a.get(0))));
        put(g, "noise", 1, 2, a -> a.size() == 1
                ? noise1(number(a.get(0)))
                : noise2(number(a.get(0)), number(a.get(1))));
        put(g, "len", 1, 1, a -> (double) length(a.get(0)));
        put(g, "int", 1, 1, a -> (double) (long) number(a.get(0)));
        put(g, "float", 1, 1, a -> number(a.get(0)));
        put(g, "str", 1, 1, a -> str(a.get(0)));
        put(g, "bool", 1, 1, a -> truth(a.get(0)));
        put(g, "range", 1, 3, a -> {
            double from = 0, to = number(a.get(0)), step = 1;
            if (a.size() >= 2) {
                from = to;
                to = number(a.get(1));
            }
            if (a.size() >= 3) step = number(a.get(2));
            if (step == 0) throw err("range 的步长不能是 0");
            ArrayList<Object> out = new ArrayList<>();
            for (double v = from; step > 0 ? v < to : v > to; v += step) {
                if (out.size() > 20000) break;
                out.add(v);
            }
            return out;
        });
        put(g, "list", 0, 1, a -> a.isEmpty() ? new ArrayList<Object>()
                : new ArrayList<Object>((ArrayList<?>) a.get(0)));

        Module math = new Module();
        for (String k : new String[]{"sin", "cos", "tan", "asin", "acos", "atan", "atan2",
                "sqrt", "exp", "log", "pow", "hypot", "floor", "ceil", "abs", "round"}) {
            math.members.put(k, g.get(k));
        }
        math.members.put("pi", Math.PI);
        math.members.put("e", Math.E);
        math.members.put("tau", Math.PI * 2);
        g.put("math", math);
        return g;
    }

    private static int length(Object o) {
        if (o instanceof ArrayList) return ((ArrayList<?>) o).size();
        if (o instanceof String) return ((String) o).length();
        throw err("len() 只认列表和字符串");
    }

    /* ---- value noise: cheap, smooth, good enough for a drifting picture ---- */

    private static double hash(int i) {
        i = (i << 13) ^ i;
        int h = (i * (i * i * 15731 + 789221) + 1376312589) & 0x7FFFFFFF;
        return h / 1073741824.0 - 1.0;
    }

    private static double noise1(double x) {
        int i = (int) Math.floor(x);
        double f = x - i;
        double u = f * f * (3 - 2 * f);
        return hash(i) * (1 - u) + hash(i + 1) * u;
    }

    private static double noise2(double x, double y) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        double fx = x - ix, fy = y - iy;
        double ux = fx * fx * (3 - 2 * fx), uy = fy * fy * (3 - 2 * fy);
        double a = hash(ix * 374761393 + iy * 668265263);
        double b = hash((ix + 1) * 374761393 + iy * 668265263);
        double c = hash(ix * 374761393 + (iy + 1) * 668265263);
        double d = hash((ix + 1) * 374761393 + (iy + 1) * 668265263);
        return (a * (1 - ux) + b * ux) * (1 - uy) + (c * (1 - ux) + d * ux) * uy;
    }

    /* ------------------------------------------------------------------ */
    /* compile                                                             */
    /* ------------------------------------------------------------------ */

    static Program compile(String src) {
        if (src == null) throw err("空的脚本");
        Program p = new Program();
        p.builtins.putAll(builtins());
        p.file = new Parser(new Lexer(src).run()).file();
        markGlobals(p.file);
        return p;
    }

    /** Notes which names each function declared {@code global}, so writes go upstairs. */
    private static void markGlobals(Node n) {
        if (n == null) return;
        if (n.op == S_DEF) {
            ArrayList<String> decl = new ArrayList<>();
            Node body = n.kids.get(n.kids.size() - 1);
            Node g = new Node(S_GLOBAL);
            collectGlobals(body, decl, 0);
            n.globals.clear();
            n.globals.addAll(decl);
            for (int i = 0; i < n.kids.size(); i++) if (n.kids.get(i) != body) markGlobals(n.kids.get(i));
            markGlobals(body);
            return;
        }
        if (n.a != null) markGlobals(n.a);
        if (n.b != null) markGlobals(n.b);
        if (n.c != null) markGlobals(n.c);
        for (int i = 0; i < n.kids.size(); i++) markGlobals(n.kids.get(i));
    }

    private static void collectGlobals(Node n, ArrayList<String> out, int nested) {
        if (n == null) return;
        if (n.op == S_DEF) return;               // its own scope
        if (n.op == S_GLOBAL) {
            for (int i = 0; i < n.names.size(); i++) out.add(n.names.get(i));
            return;
        }
        if (n.a != null) collectGlobals(n.a, out, nested);
        if (n.b != null) collectGlobals(n.b, out, nested);
        if (n.c != null) collectGlobals(n.c, out, nested);
        for (int i = 0; i < n.kids.size(); i++) collectGlobals(n.kids.get(i), out, nested);
    }
}
