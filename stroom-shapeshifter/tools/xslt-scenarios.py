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
def el(name, *body): return {"element": {"name": name, "omit-if-empty": False, "body": list(body)}}
def at(name, *body): return {"attribute": {"name": name, "omit-if-empty": False, "body": list(body)}}
def vo(*parts): return {"value-of": R(*parts)}
def apply(sel, mode, params=None):
    d = {"select": sel, "mode": mode}
    if params: d["with-param"] = params
    return {"apply-templates": d}
def capture(name, ref): return {"name": name, "select": {"select": ref}}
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
        t["match"] = match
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
    # data[@name='X']/@value: each data put in a map by its name, then get (design 42's win_sec_xml_native).
    p = P("s04_child_by_name")
    p.source("events", lambda a: [a])
    field = lambda n: at(n, vo(get("fields", n)))
    p.t("record", {"path": "record[*]"}, [
        apply(R(lab("data")), "data"),
        el("event", field("time"), field("user"), field("action"))],
        mode="top", declarations=[decl("fields", "map")])
    p.t("data", {"path": "[*]"}, [], mode="data", captures=[
        {"name": "fields", "select": {"key-value": {"key_ref": R(lab("@name")), "value_ref": R(lab("@value"))}}}])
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

# One child alone: X2 makes it the one value, not a list of one (design 42 X3).
DATA_ONE = """
<records>
  <record><data name="time" value="09:00"/><data name="user" value="alice"/></record>
  <record><data name="user" value="bob"/></record>
</records>"""

@scenario
def s04b_single_child():
    # S4's spelling over a record with one data child: [*] over a dispatched single value (F2).
    p = P("s04b_single_child")
    p.source("events", lambda a: [a])
    field = lambda n: at(n, vo(get("fields", n)))
    p.t("record", {"path": "record[*]"}, [
        apply(R(lab("data")), "data"),
        el("event", field("time"), field("user"))],
        mode="top", declarations=[decl("fields", "map")])
    p.t("data", {"path": "[*]"}, [], mode="data", captures=[
        {"name": "fields", "select": {"key-value": {"key_ref": R(lab("@name")), "value_ref": R(lab("@value"))}}}])
    write(p.name, DATA_ONE, """
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event time="{data[@name='time']/@value}" user="{data[@name='user']/@value}"/>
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
    # copy-of select=".": the record written as it stands (G1). A wall: no configuration.
    write("s15_copy_of", BATCH, """
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}"><xsl:copy-of select="."/></event>
  </xsl:template>""")

DECORATE = """
<Events>
  <Event><Device><IPAddress>10.0.0.1</IPAddress><Data Name="FileNo" Value="7"/></Device><User><Id>alice</Id></User></Event>
  <Event><Device><IPAddress>10.0.0.2</IPAddress></Device><User><Id>bob</Id></User><Note>kept <b>as</b> is</Note></Event>
</Events>"""

@scenario
def s16_identity_override():
    # Decoration: everything copied, one element rewritten (G1). A wall: no configuration.
    write("s16_identity_override", DECORATE, """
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
  </xsl:template>""")

if __name__ == '__main__':
    for n in (sys.argv[1:] or S):
        S[n]()
        print('wrote', n)
