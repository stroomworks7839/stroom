<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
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
  </xsl:template>
</xsl:stylesheet>
