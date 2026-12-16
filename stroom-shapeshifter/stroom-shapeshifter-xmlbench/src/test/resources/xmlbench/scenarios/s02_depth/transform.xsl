<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/tree">
    <nodes><xsl:apply-templates select="node"/></nodes>
  </xsl:template>
  <xsl:template match="node">
    <n name="{@name}" depth="{count(ancestor::node)}"/>
    <xsl:apply-templates select="node"/>
  </xsl:template>
</xsl:stylesheet>
