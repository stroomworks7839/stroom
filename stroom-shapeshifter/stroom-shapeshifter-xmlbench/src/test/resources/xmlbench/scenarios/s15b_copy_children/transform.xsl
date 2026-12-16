<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/b:batch" xmlns:b="urn:b">
    <events xsl:exclude-result-prefixes="b"><xsl:apply-templates select="b:record"/></events>
  </xsl:template>
  <xsl:template match="b:record" xmlns:b="urn:b" xmlns:x="urn:x">
    <event xsl:exclude-result-prefixes="b x"><xsl:copy-of select="@x:id"/><addr><xsl:copy-of select="b:ip"/></addr>
      <xsl:copy-of select="b:user"/><xsl:copy-of select="."/></event>
  </xsl:template>
</xsl:stylesheet>
