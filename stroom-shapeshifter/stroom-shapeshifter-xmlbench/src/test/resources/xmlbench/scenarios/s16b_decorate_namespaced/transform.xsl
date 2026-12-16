<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="node() | @*">
    <xsl:copy><xsl:apply-templates select="node() | @*"/></xsl:copy>
  </xsl:template>
  <xsl:template match="l:entry/@id[. = '1']" xmlns:l="urn:log">
    <xsl:attribute name="ref" select="."/>
  </xsl:template>
</xsl:stylesheet>
