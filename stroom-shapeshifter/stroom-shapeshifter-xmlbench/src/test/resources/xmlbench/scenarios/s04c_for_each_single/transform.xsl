<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event><xsl:for-each select="data"><field name="{@name}"/></xsl:for-each></event>
  </xsl:template>
</xsl:stylesheet>
