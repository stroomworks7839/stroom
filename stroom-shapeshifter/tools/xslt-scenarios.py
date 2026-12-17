#!/usr/bin/env python3
"""Write design 52's XSLT scenarios: input.xml, transform.xsl and project.json per directory.

    tools/xslt-scenarios.py [scenario ...]

Writes every scenario, or only those named (e.g. s02_depth), to
stroom-shapeshifter-xmlbench/src/test/resources/xmlbench/scenarios/, which TestXsltScenarios runs:
the transform through Saxon, the project through Shapeshifter, and the two outputs compared. A
scenario with no Shapeshifter project yet (design 52 §5) writes no project.json. Edit a scenario
here and regenerate it; the files are written, never edited by hand.
"""

import json
import os
import sys

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..',
                   'stroom-shapeshifter-xmlbench', 'src', 'test', 'resources', 'xmlbench', 'scenarios')

def T(s): return {"text": s}
def R(*parts): return {"parts": list(parts)}
def lab(l): return {"capture": {"label": l}}
def cur(): return {"capture": {"group": 0}}
def var(v): return {"capture": {"var_id": v, "group": 0}}
def pv(v): return {"capture": {"var_id": v}}
def get(of, key, default=None):
    g = {"of": of, "key": key}
    if default is not None: g["default"] = default
    return {"get": g}
def find(of, key, value): return {"find": {"of": of, "key": key, "value": value}}
# data[@name='X']/@value, as find spells it (design 52 G2)
def named(of, name, member, by="@name"): return get(R(find(of, by, name)), member)
def el(name, *body): return {"element": {"name": name, "omit-if-empty": False, "body": list(body)}}
def at(name, *body): return {"attribute": {"name": name, "omit-if-empty": False, "body": list(body)}}
def vo(*parts): return {"value-of": R(*parts)}
def apply(sel, mode, params=None):
    d = {"select": sel, "mode": mode}
    if params: d["with-param"] = params
    return {"apply-templates": d}
def capture(name, ref): return {"name": name, "select": {"select": ref}}
def cp(ref): return {"copy": {"select": ref}}
def decl(name, type="scalar"): return {"name": name, "type": type}

class P:
    def __init__(self, name):
        self.name, self.templates, self.n = name, [], 0
    def t(self, name, match, body, mode=None, **kw):
        self.n += 1
        t = {"id": "52%06d-0000-0000-0000-%012d" % (int(self.name[1:3]), self.n), "name": name}
        if mode: t["mode"] = mode
        for k in ("param", "declarations"):
            if k in kw: t[k] = kw.pop(k)
        if match is not None: t["match"] = match
        if "captures" in kw: t["captures"] = kw.pop("captures")
        t["body"] = body
        assert not kw, kw
        self.templates.append(t)
        return self
    def source(self, root, inner, mode="top", declarations=None):
        body = [{"call": {"function": "xml", "select": [R(cur())], "name": "events"}}]
        return self.t("document", "source", [el(root, *body, *inner(apply(R(var("events")), mode)))],
                      **({"declarations": declarations} if declarations else {}))
    def json(self):
        return {"name": self.name, "version": 5,
                "source": {"buffer_size": 20000, "ignore_errors": False, "encoding": "utf-8"},
                "templates": self.templates}

XSL_HEAD = '<?xml version="1.0" encoding="UTF-8"?>\n<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">\n'
XSL_TAIL = '</xsl:stylesheet>\n'

def write(name, input_xml, xsl, project=None):
    d = os.path.join(OUT, name); os.makedirs(d, exist_ok=True)
    open(os.path.join(d, 'input.xml'), 'w').write('<?xml version="1.0" encoding="UTF-8"?>\n' + input_xml.strip() + '\n')
    open(os.path.join(d, 'transform.xsl'), 'w').write(XSL_HEAD + xsl.strip('\n') + '\n' + XSL_TAIL)
    p = os.path.join(d, 'project.json')
    if project is not None:
        open(p, 'w').write(json.dumps(project.json(), indent=1) + '\n')
    elif os.path.exists(p):
        os.remove(p)

# The records every scenario that needs no other shape reads.
BATCH = '''
<batch host="web01">
  <record><time>09:00</time><user>alice</user><action>login</action><bytes>120</bytes></record>
  <record><time>09:05</time><user>bob</user><action>login</action><bytes>80</bytes></record>
  <record><time>09:07</time><user>alice</user><action>read</action><bytes>300</bytes></record>
  <record><time>09:12</time><user>carol</user><action>login</action><bytes>50</bytes></record>
  <record><time>09:20</time><user>bob</user><action>logout</action><bytes>0</bytes></record>
  <record><time>09:31</time><user>alice</user><action>logout</action><bytes>10</bytes></record>
</batch>'''

# Stroom's data splitter shape, the corpus's commonest (design 52 §2.3).
DATA = '''
<records>
  <record><data name="time" value="09:00"/><data name="user" value="alice"/><data name="action" value="login"/></record>
  <record><data name="user" value="bob"/><data name="time" value="09:05"/><data name="action" value="read"/></record>
  <record><data name="time" value="09:07"/><data name="action" value="logout"/></record>
</records>'''

TREE = '''
<tree>
  <node name="a">
    <node name="b">
      <node name="c"/>
    </node>
    <node name="d"/>
  </node>
  <node name="e"/>
</tree>'''

S = {}
def scenario(f): S[f.__name__] = f; return f

@scenario
def s01_ancestor_value():
    # The ancestor's attribute, read before its children pass, kept in a variable they read.
    p = P("s01_ancestor_value")
    p.source("events", lambda a: [a], declarations=[decl("host")])
    p.t("host", {"path": "@host"}, [], mode="top", captures=[capture("host", R(cur()))])
    p.t("record", {"path": "record[*]"}, [el("event",
        at("host", vo(var("host"))), at("user", vo(lab("user"))), at("action", vo(lab("action"))))], mode="top")
    write(p.name, BATCH, '''
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event host="{../@host}" user="{user}" action="{action}"/>
  </xsl:template>''', p)

@scenario
def s02_depth():
    # count(ancestor::node): a parameter one more at each nested dispatch. The top level hands its
    # record, group 0, to the one recursive template (design 52 F3).
    p = P("s02_depth")
    p.source("nodes", lambda a: [a])
    p.t("top", {"path": "node[*]"}, [apply(R(cur()), "node")], mode="top")
    p.t("node", "path", [
        el("n", at("name", vo(lab("@name"))), at("depth", vo(var("depth")))),
        {"add": {"select": [R(var("depth")), R(T("1"))], "name": "deeper"}},
        apply(R(lab("node")), "node", [["depth", R(var("deeper"))]])],
        mode="node", param=[{"name": "depth", "default": "0"}], declarations=[decl("deeper")])
    write(p.name, TREE, '''
  <xsl:template match="/tree">
    <nodes><xsl:apply-templates select="node"/></nodes>
  </xsl:template>
  <xsl:template match="node">
    <n name="{@name}" depth="{count(ancestor::node)}"/>
    <xsl:apply-templates select="node"/>
  </xsl:template>''', p)

@scenario
def s03_parent_name():
    # ../@name: the parent passes its own name down, the top level handing its record on whole.
    p = P("s03_parent_name")
    p.source("nodes", lambda a: [a])
    p.t("top", {"path": "node[*]"}, [apply(R(cur()), "node")], mode="top")
    p.t("node", "path", [
        el("n", at("name", vo(lab("@name"))), at("parent", vo(var("parent")))),
        apply(R(lab("node")), "node", [["parent", R(lab("@name"))]])],
        mode="node", param=[{"name": "parent", "default": ""}])
    write(p.name, TREE, '''
  <xsl:template match="/tree">
    <nodes><xsl:apply-templates select="node"/></nodes>
  </xsl:template>
  <xsl:template match="node">
    <n name="{@name}" parent="{../@name}"/>
    <xsl:apply-templates select="node"/>
  </xsl:template>''', p)

@scenario
def s04_child_by_name():
    # data[@name='X']/@value: the first data whose @name is X, then its @value (design 52 G2).
    p = P("s04_child_by_name")
    p.source("events", lambda a: [a])
    field = lambda n: at(n, vo(named(R(lab("data")), n, "@value")))
    p.t("record", {"path": "record[*]"}, [el("event", field("time"), field("user"), field("action"))],
        mode="top")
    write(p.name, DATA, '''
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event time="{data[@name='time']/@value}" user="{data[@name='user']/@value}" action="{data[@name='action']/@value}"/>
  </xsl:template>''', p)

def fn(name): return {"function": {"name": name}}
def setvar(name, *parts): return {"variable": {"name": name, "body": [vo(*parts)]}}
def iff(test, *then): return {"if": {"test": test, "then": list(then)}}
def exists(ref): return {"exists": {"select": ref}}
def eq(left, right): return {"eq": {"left": {"ref": left}, "right": {"ref": right}}}
def ne(left, right): return {"ne": {"left": {"ref": left}, "right": {"ref": right}}}
def each(ref): return {"each": {"of": ref}}
def children(ref): return {"children": {"of": ref}}
def call(name, params=()): return {"call-template": {"name": name, "with-param": list(params)}}

# One child alone: X2 makes it the one value, not a list of one (design 42 X3).
DATA_ONE = """
<records>
  <record><data name="time" value="09:00"/><data name="user" value="alice"/></record>
  <record><data name="user" value="bob"/></record>
</records>"""

@scenario
def s04b_single_child():
    # S4's spelling over a record with one data child: find reads one child as a list of one (G2, F4).
    p = P("s04b_single_child")
    p.source("events", lambda a: [a])
    field = lambda n: at(n, vo(named(R(lab("data")), n, "@value")))
    p.t("record", {"path": "record[*]"}, [el("event", field("time"), field("user"))], mode="top")
    write(p.name, DATA_ONE, """
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event time="{data[@name='time']/@value}" user="{data[@name='user']/@value}"/>
  </xsl:template>""", p)

# A record naming one field twice: find is the first, as [1] is (design 52 §11).
DATA_REPEATED = """
<records>
  <record><data name="time" value="09:00"/><data name="user" value="alice"/><data name="time" value="09:01"/></record>
  <record><data name="user" value="bob"/></record>
</records>"""

@scenario
def s04d_repeated_name():
    # find is data[@name='X'][1]: the first of two data of one name, none for a name not there.
    p = P("s04d_repeated_name")
    p.source("events", lambda a: [a])
    field = lambda n: at(n, vo(named(R(lab("data")), n, "@value")))
    p.t("record", {"path": "record[*]"}, [el("event", field("time"), field("user"))], mode="top")
    write(p.name, DATA_REPEATED, """
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event time="{data[@name='time'][1]/@value}" user="{data[@name='user'][1]/@value}"/>
  </xsl:template>""", p)

@scenario
def s04c_for_each_single():
    # for-each select="data" over a record with one data child: X2 makes the lone child a value,
    # a map, and two a list, so the walk is over each of them, one or many (design 52 F4).
    p = P("s04c_for_each_single")
    p.source("events", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [el("event", {"for-each": {"select": R(each(R(lab("data")))), "as": "d",
        "body": [el("field", at("name", vo(get(R(var("d")), "@name"))))]}})], mode="top")
    write(p.name, DATA_ONE, """
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event><xsl:for-each select="data"><field name="{@name}"/></xsl:for-each></event>
  </xsl:template>""", p)

@scenario
def s05_read_ahead():
    # A later child's value in the parent's start tag: the record is built before the body runs.
    p = P("s05_read_ahead")
    p.source("events", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [el("event", at("bytes", vo(lab("bytes"))), vo(lab("time")))], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event bytes="{bytes}"><xsl:value-of select="time"/></event>
  </xsl:template>""", p)

@scenario
def s06_child_by_place():
    # data[2]/@value: the list's second element.
    p = P("s06_child_by_place")
    p.source("events", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [el("event",
        at("second", vo(get({"parts": [get(R(lab("data")), "2")]}, "@value"))))], mode="top")
    write(p.name, DATA, """
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event second="{data[2]/@value}"/>
  </xsl:template>""", p)

@scenario
def s07_earlier_sibling():
    # preceding-sibling::record[1]/user: kept in a variable as each record passes.
    p = P("s07_earlier_sibling")
    p.source("events", lambda a: [a], declarations=[decl("previous")])
    p.t("record", {"path": "record[*]"}, [
        el("event", at("user", vo(lab("user"))), at("previous", vo(var("previous")))),
        setvar("previous", lab("user"))], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}" previous="{preceding-sibling::record[1]/user}"/>
  </xsl:template>""", p)

@scenario
def s08_later_sibling():
    # following-sibling::record[1]/user: one record held, written when the next arrives.
    p = P("s08_later_sibling")
    held = lambda nxt: el("event", at("user", vo(var("held_user"))), at("next", *nxt))
    p.source("events", lambda a: [a, iff(exists(R(var("held_user"))), held([]))],
             declarations=[decl("held_user")])
    p.t("record", {"path": "record[*]"}, [
        iff(exists(R(var("held_user"))), held([vo(lab("user"))])),
        setvar("held_user", lab("user"))], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}" next="{following-sibling::record[1]/user}"/>
  </xsl:template>""", p)

USERS = BATCH.replace("</batch>", """  <users>
    <user id="alice" dept="ops"/>
    <user id="bob" dept="dev"/>
    <user id="carol" dept="sec"/>
  </users>
</batch>""")

@scenario
def s09_key_lookup():
    # key('user', user)/@dept, the users after the records: a first dispatch fills a map, a second reads it.
    p = P("s09_key_lookup")
    p.source("events", lambda a: [apply(R(var("events")), "index"), a], declarations=[decl("depts", "map")])
    p.t("user", {"path": "users.user[*]"}, [], mode="index", captures=[
        {"name": "depts", "select": {"key-value": {"key_ref": R(lab("@id")), "value_ref": R(lab("@dept"))}}}])
    p.t("record", {"path": "record[*]"}, [el("event",
        at("user", vo(lab("user"))), at("dept", vo(get("depts", R(lab("user"))))))], mode="top")
    write(p.name, USERS, """
  <xsl:key name="user" match="user" use="@id"/>
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}" dept="{key('user', user)/@dept}"/>
  </xsl:template>""", p)

@scenario
def s11_group_by():
    # for-each-group group-by user: the users kept in a list, totals in a map, grouped at the end.
    p = P("s11_group_by")
    p.source("users", lambda a: [a, {"for-each-group": {"select": R(var("users")), "group_by": None, "body": [
        el("user", at("name", vo(fn("groupKey"))), at("records", vo(fn("groupSize"))),
           at("bytes", vo(get("totals", R(fn("groupKey"))))))]}}],
        declarations=[decl("users", "list"), decl("totals", "map")])
    p.t("record", {"path": "record[*]"}, [
        {"append": {"name": "users", "select": R(lab("user"))}},
        {"add": {"select": [R(get("totals", R(lab("user")), "0")), R(lab("bytes"))], "name": "total"}},
        {"put": {"name": "totals", "key": R(lab("user")), "select": R(var("total"))}}],
        mode="top", declarations=[decl("total")])
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <users>
      <xsl:for-each-group select="record" group-by="user">
        <user name="{current-grouping-key()}" records="{count(current-group())}" bytes="{sum(current-group()/bytes)}"/>
      </xsl:for-each-group>
    </users>
  </xsl:template>""", p)

# Runs of one level, for grouping the adjacent.
LEVELS = """
<log>
  <line><level>INFO</level><msg>start</msg></line>
  <line><level>INFO</level><msg>ready</msg></line>
  <line><level>WARN</level><msg>slow</msg></line>
  <line><level>WARN</level><msg>slower</msg></line>
  <line><level>WARN</level><msg>stalled</msg></line>
  <line><level>INFO</level><msg>recovered</msg></line>
  <line><level>ERROR</level><msg>lost</msg></line>
</log>"""

@scenario
def s12_group_adjacent():
    # for-each-group group-adjacent: the open group held in variables, written by a named template
    # when a line of another level arrives, and by the source after the last.
    p = P("s12_group_adjacent")
    p.source("runs", lambda a: [a, iff(exists(R(var("open_level"))), call("run"))],
             declarations=[decl("open_level"), decl("open_msgs", "list")])
    p.t("line", {"path": "line[*]"}, [
        iff({"and": [exists(R(var("open_level"))), ne(R(var("open_level")), R(lab("level")))]},
            call("run"), {"clear": {"name": "open_msgs"}}),
        setvar("open_level", lab("level")),
        {"append": {"name": "open_msgs", "select": R(lab("msg"))}}], mode="top")
    # string-join joins the references it is given, not a list's entries, so the text is walked
    p.t("run", None, [
        el("run", at("level", vo(var("open_level"))), at("lines", vo({"size": {"of": "open_msgs"}})),
           at("text", {"for-each": {"select": R(var("open_msgs")), "as": "msg", "body": [
               iff({"not": {"is-first": {}}}, vo(T(" "))), vo(var("msg"))]}}))])
    write(p.name, LEVELS, """
  <xsl:template match="/log">
    <runs>
      <xsl:for-each-group select="line" group-adjacent="level">
        <run level="{current-grouping-key()}" lines="{count(current-group())}" text="{string-join(current-group()/msg, ' ')}"/>
      </xsl:for-each-group>
    </runs>
  </xsl:template>""", p)

@scenario
def s13_sort():
    # xsl:sort by bytes, descending: parallel lists, one sorted, the other reached by index().
    p = P("s13_sort")
    p.source("events", lambda a: [a, {"for-each": {"select": R(var("bytes")), "as": "b",
        "sort": [{"by": R(var("b")), "order": "descending", "as": "number"}],
        "body": [el("event", at("user", vo(get("users", R(fn("index"))))), at("bytes", vo(var("b"))))]}}],
        declarations=[decl("users", "list"), decl("bytes", "list")])
    p.t("record", {"path": "record[*]"}, [
        {"append": {"name": "users", "select": R(lab("user"))}},
        {"append": {"name": "bytes", "select": R(lab("bytes"))}}], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events>
      <xsl:for-each select="record">
        <xsl:sort select="bytes" data-type="number" order="descending"/>
        <event user="{user}" bytes="{bytes}"/>
      </xsl:for-each>
    </events>
  </xsl:template>""", p)

@scenario
def s14_count_first():
    # count(record) in the root's start tag, before any record: a first pass counts, the second writes.
    p = P("s14_count_first")
    p.t("document", "source", [
        {"call": {"function": "xml", "select": [R(cur())], "name": "events"}},
        apply(R(var("events")), "count"),
        el("events", at("count", vo(get({"parts": [{"size": {"of": "seen"}}]}, None) if False else {"size": {"of": "seen"}})),
           apply(R(var("events")), "top"))],
        declarations=[decl("seen", "list")])
    p.t("counted", {"path": "record[*]"}, [{"append": {"name": "seen", "select": R(lab("user"))}}], mode="count")
    p.t("record", {"path": "record[*]"}, [el("event", at("user", vo(lab("user"))))], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events count="{count(record)}"><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}"/>
  </xsl:template>""", p)

@scenario
def s15_copy_of():
    # copy-of select=".": the record written as it stands, kept as the reader read it (G1b).
    p = P("s15_copy_of")
    p.source("events", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [el("event", at("user", vo(lab("user"))), cp(R(cur())))], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}"><xsl:copy-of select="."/></event>
  </xsl:template>""", p)

# Records in namespaces, with a comment and a processing instruction among their children.
NAMESPACED = """
<batch xmlns="urn:b" xmlns:x="urn:x">
  <record x:id="1"><user>alice</user><!-- seen --><ip>10.0.0.1</ip><x:tag>a</x:tag><?audit on?><user>bob</user></record>
  <record x:id="2"><user>carol</user><ip>10.0.0.2</ip></record>
</batch>"""

@scenario
def s15b_copy_children():
    # copy-of an attribute and of children by name, inside new elements, then of the record: each
    # node with the namespaces in scope where it stood, comments and instructions with it (G1b).
    p = P("s15b_copy_children")
    p.source("events", lambda a: [a])
    # Every binding a copied child has is one it uses or one its output has in scope already:
    # Saxon 9.9 can drop one in scope and unused from a copy, after another copy declared it
    # (design 52 §10.8)
    p.t("record", {"path": "record[*]"}, [el("event", cp(R(lab("@id"))), el("addr", cp(R(lab("ip")))),
        cp(R(lab("user"))), cp(R(cur())))], mode="top")
    write(p.name, NAMESPACED, """
  <xsl:template match="/b:batch" xmlns:b="urn:b">
    <events xsl:exclude-result-prefixes="b"><xsl:apply-templates select="b:record"/></events>
  </xsl:template>
  <xsl:template match="b:record" xmlns:b="urn:b" xmlns:x="urn:x">
    <event xsl:exclude-result-prefixes="b x"><xsl:copy-of select="@x:id"/><addr><xsl:copy-of select="b:ip"/></addr>
      <xsl:copy-of select="b:user"/><xsl:copy-of select="."/></event>
  </xsl:template>""", p)

DECORATE = """
<Events>
  <Event><Device><IPAddress>10.0.0.1</IPAddress><Data Name="FileNo" Value="7"/></Device><User><Id>alice</Id></User></Event>
  <Event><Device><IPAddress>10.0.0.2</IPAddress></Device><User><Id>bob</Id></User><Note>kept <b>as</b> is</Note></Event>
</Events>"""

def through(sel, mode): return {"apply-templates": {"select": sel, "mode": mode, "on_no_match": "copy"}}

@scenario
def s16_identity_override():
    # Decoration: everything copied through, one element rewritten (G1c). The events dispatched with
    # on_no_match copy, as on-no-match="shallow-copy" is; the Device's FileNo found as S4 finds data.
    p = P("s16_identity_override")
    p.t("document", "source", [{"call": {"function": "xml", "select": [R(cur())], "name": "events"}},
                               through(R(var("events")), "top")])
    file_no = named(R(lab("Data")), "FileNo", "@Value", by="@Name")
    p.t("device", {"path": "Event[*].Device"}, [
        el("Device", cp(R(lab("IPAddress"))),
           iff(exists(R(file_no)), el("Location", vo(T("room-"), file_no))))],
        mode="top")
    write(p.name, DECORATE, """
  <xsl:template match="node() | @*">
    <xsl:copy><xsl:apply-templates select="node() | @*"/></xsl:copy>
  </xsl:template>
  <xsl:template match="Device">
    <Device>
      <xsl:copy-of select="IPAddress"/>
      <xsl:if test="Data[@Name='FileNo']/@Value">
        <Location><xsl:value-of select="concat('room-', Data[@Name='FileNo']/@Value)"/></Location>
      </xsl:if>
    </Device>
  </xsl:template>""", p)

# A log in two namespaces, a comment before it, and mixed content, a comment and an instruction
# inside its entries.
DECORATE_NAMESPACED = """
<!-- head -->
<log xmlns="urn:log" xmlns:g="urn:geo">
  <entry g:zone="eu" id="1"><host>a</host><!-- note --><msg>mixed <b>bold</b> text</msg><?trace 1?></entry>
  <entry id="2"><host>b</host></entry>
</log>"""

@scenario
def s16b_decorate_namespaced():
    # Copied through with its namespaces, comments, instructions and mixed content as they stood;
    # one attribute replaced where its conditions hold, and copied as it stood where they do not (G1c).
    p = P("s16b_decorate_namespaced")
    p.t("document", "source", [{"call": {"function": "xml", "select": [R(cur())], "name": "events"}},
                               through(R(var("events")), "top")])
    p.t("id", {"path": "entry[*].@id", "conditions": {"test": {"eq": {"left": {"ref": R(cur())},
                                                                      "right": {"value": "1"}}}}},
        [at("ref", vo(cur()))], mode="top")
    write(p.name, DECORATE_NAMESPACED, """
  <xsl:template match="node() | @*">
    <xsl:copy><xsl:apply-templates select="node() | @*"/></xsl:copy>
  </xsl:template>
  <xsl:template match="l:entry/@id[. = '1']" xmlns:l="urn:log">
    <xsl:attribute name="ref" select="."/>
  </xsl:template>""", p)

@scenario
def s17_any_element():
    # match="*" and name(): the record picked whole, group 0 (design 52 F3), and its members walked
    # by key; no route names them.
    p = P("s17_any_element")
    p.source("records", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [el("record", {"for-each": {"select": R(cur()), "as": "v", "as_key": "k",
        "body": [el("field", at("name", vo(var("k"))), at("value", vo(var("v"))))]}})], mode="top")
    write(p.name, BATCH, """
  <xsl:template match="/batch">
    <records><xsl:apply-templates select="record"/></records>
  </xsl:template>
  <xsl:template match="record">
    <record><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></record>
  </xsl:template>""", p)

# Differently named siblings interleaved: what X2's map does not keep (G3).
INTERLEAVED = """
<mail>
  <message><to>alice</to><cc>bob</cc><to>carol</to></message>
</mail>"""

@scenario
def s17b_interleaved():
    # S17's walk where a name repeats around another: children are in the order they came (G3), so
    # the cc between the two to's is written between them; each child a map of one, walked by name.
    p = P("s17b_interleaved")
    p.source("messages", lambda a: [a])
    p.t("message", {"path": "message[*]"}, [el("message", {"for-each": {"select": R(children(R(cur()))),
        "as": "c", "body": [{"for-each": {"select": R(var("c")), "as": "v", "as_key": "k",
            "body": [el("field", at("name", vo(var("k"))), at("value", vo(var("v"))))]}}]}})], mode="top")
    write(p.name, INTERLEAVED, """
  <xsl:template match="/mail">
    <messages><xsl:apply-templates select="message"/></messages>
  </xsl:template>
  <xsl:template match="message">
    <message><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></message>
  </xsl:template>""", p)

@scenario
def s17c_handed_on():
    # S17b's walk in a mode the message is handed into: the template asking for children is not at
    # the pick, but is reached by a dispatch of its record, so the reader keeps their order (G3).
    p = P("s17c_handed_on")
    p.source("messages", lambda a: [a])
    p.t("message", {"path": "message[*]"}, [apply(R(cur()), "fields")], mode="top")
    p.t("fields", "path", [el("message", {"for-each": {"select": R(children(R(cur()))),
        "as": "c", "body": [{"for-each": {"select": R(var("c")), "as": "v", "as_key": "k",
            "body": [el("field", at("name", vo(var("k"))), at("value", vo(var("v"))))]}}]}})], mode="fields")
    write(p.name, INTERLEAVED, """
  <xsl:template match="/mail">
    <messages><xsl:apply-templates select="message"/></messages>
  </xsl:template>
  <xsl:template match="message">
    <xsl:apply-templates select="." mode="fields"/>
  </xsl:template>
  <xsl:template match="message" mode="fields">
    <message><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></message>
  </xsl:template>""", p)

@scenario
def s17d_walked_items():
    # S17b's walk over a reader's items, a for-each over its events with no template at its pick:
    # an item keeps the order its elements' children came in (G3).
    p = P("s17d_walked_items")
    walk = lambda of, body: {"for-each": {"select": R(children(R(var(of)))), "as": "c" + of, "body": [
        {"for-each": {"select": R(var("c" + of)), "as": "v" + of, "as_key": "k" + of, "body": body}}]}}
    field = el("field", at("name", vo(var("kvmail"))), at("value", vo(var("vvmail"))))
    p.t("document", "source", [{"call": {"function": "xml", "select": [R(cur())], "name": "events"}},
        el("messages", {"for-each": {"select": R(var("events")), "as": "mail", "body": [
            walk("mail", [el("message", walk("vmail", [field]))])]}})])
    write(p.name, INTERLEAVED, """
  <xsl:template match="/mail">
    <messages><xsl:for-each select="message">
      <message><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></message>
    </xsl:for-each></messages>
  </xsl:template>""", p)

AUDIT = """
<audit>
  <login user="alice" at="09:00"/>
  <read user="alice" at="09:07"/>
  <login user="bob" at="09:05"/>
  <logout user="bob" at="09:20"/>
  <logout user="alice" at="09:31"/>
</audit>"""

@scenario
def s18_union():
    # match="login | logout": a template per path, each calling one named template that reads the
    # record it was called from, group 0 handed on (design 52 F3); the other elements passed over.
    p = P("s18_union")
    p.source("edges", lambda a: [a])
    for kind in ("login", "logout"):
        p.t(kind, {"path": kind + "[*]"}, [call("edge", [["kind", R(T(kind))]])], mode="top")
    p.t("edge", None, [el("edge", at("kind", vo(var("kind"))), at("user", vo(get(R(cur()), "@user"))),
        at("at", vo(get(R(cur()), "@at"))))], param=[{"name": "kind"}])
    write(p.name, AUDIT, """
  <xsl:template match="/audit">
    <edges><xsl:apply-templates select="*"/></edges>
  </xsl:template>
  <xsl:template match="login | logout">
    <edge kind="{name()}" user="{@user}" at="{@at}"/>
  </xsl:template>
  <xsl:template match="*"/>""", p)

WRAPPED = """
<batch>
  <record><user>alice</user><payload>&lt;detail&gt;&lt;file&gt;a.txt&lt;/file&gt;&lt;size&gt;120&lt;/size&gt;&lt;/detail&gt;</payload></record>
  <record><user>bob</user><payload>&lt;detail&gt;&lt;size&gt;80&lt;/size&gt;&lt;file&gt;b.txt&lt;/file&gt;&lt;/detail&gt;</payload></record>
</batch>"""

@scenario
def s19_parse_and_walk():
    # parse-xml(payload) walked again: the XML reader called on the field's value (design 51 §5),
    # and its events dispatched to a mode that keeps what the event needs.
    p = P("s19_parse_and_walk")
    p.source("events", lambda a: [a])
    p.t("record", {"path": "record[*]"}, [
        {"call": {"function": "xml", "select": [R(lab("payload"))], "name": "detail"}},
        apply(R(var("detail")), "detail"),
        el("event", at("user", vo(lab("user"))), at("file", vo(var("file"))), at("size", vo(var("size"))))],
        mode="top", declarations=[decl("file"), decl("size")])
    for field in ("file", "size"):
        p.t(field, {"path": field}, [], mode="detail", captures=[capture(field, R(cur()))])
    write(p.name, WRAPPED, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <xsl:variable name="detail" select="parse-xml(payload)"/>
    <event user="{user}" file="{$detail//file}" size="{$detail/detail/size}"/>
  </xsl:template>""", p)

LINES = """
<log>
  <line><when>2026-12-16T09:00:05Z</when><path>/var/log/app/server.log</path><msg>user=alice action=login</msg><ip>10.0.0.1</ip></line>
  <line><when>2026-12-16T17:45:30Z</when><path>/srv/web/access.log</path><msg>user=bob action=logout</msg><ip>192.168.1.20</ip></line>
</log>"""

@scenario
def s20_string_functions():
    # The corpus's string and date functions, each an instruction binding its result.
    p = P("s20_string_functions")
    p.source("events", lambda a: [a])
    names = ["instant", "date", "parts", "dir", "after_user", "user", "after_action", "action", "dashed", "prefix"]
    p.t("line", {"path": "line[*]"}, [
        {"parse-date": {"select": [R(lab("when"))], "pattern": "iso", "name": "instant"}},
        {"format-date": {"select": [R(var("instant"))], "pattern": "dd/MM/yyyy HH:mm", "timezone": "UTC",
                         "name": "date"}},
        {"tokenize": {"select": [R(lab("path"))], "delimiter": "/", "name": "parts"}},
        {"replace": {"select": [R(lab("path"))], "pattern": "/[^/]*$", "replacement": "", "is_regex": True,
                     "name": "dir"}},
        {"substring-after": {"select": [R(lab("msg"))], "marker": "user=", "name": "after_user"}},
        {"substring-before": {"select": [R(var("after_user"))], "marker": " ", "name": "user"}},
        {"substring-after": {"select": [R(lab("msg"))], "marker": "action=", "name": "after_action"}},
        {"upper-case": {"select": [R(var("after_action"))], "name": "action"}},
        {"translate": {"select": [R(lab("ip"))], "from": ["."], "to": ["-"], "name": "dashed"}},
        {"substring": {"select": [R(lab("ip"))], "start": 1, "length": 4, "name": "prefix"}},
        el("event", at("date", vo(var("date"))), at("file", vo({"last": {"of": "parts"}})),
           at("dir", vo(var("dir"))), at("user", vo(var("user"))), at("action", vo(var("action"))),
           at("ip", vo(var("dashed"))), at("prefix", vo(var("prefix"))))],
        mode="top", declarations=[decl(n, "list" if n == "parts" else "scalar") for n in names])
    write(p.name, LINES, """
  <xsl:template match="/log">
    <events><xsl:apply-templates select="line"/></events>
  </xsl:template>
  <xsl:template match="line" xmlns:xs="http://www.w3.org/2001/XMLSchema">
    <event xsl:exclude-result-prefixes="xs" date="{format-dateTime(xs:dateTime(when), '[D01]/[M01]/[Y0001] [H01]:[m01]')}"
           file="{tokenize(path, '/')[last()]}"
           dir="{replace(path, '/[^/]*$', '')}"
           user="{substring-before(substring-after(msg, 'user='), ' ')}"
           action="{upper-case(substring-after(msg, 'action='))}"
           ip="{translate(ip, '.', '-')}"
           prefix="{substring(ip, 1, 4)}"/>
  </xsl:template>""", p)

if __name__ == '__main__':
    for n in (sys.argv[1:] or S):
        S[n]()
        print('wrote', n)
