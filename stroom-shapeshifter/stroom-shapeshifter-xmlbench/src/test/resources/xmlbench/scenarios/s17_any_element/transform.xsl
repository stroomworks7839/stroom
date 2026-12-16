<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/batch">
    <records><xsl:apply-templates select="record"/></records>
  </xsl:template>
  <xsl:template match="record">
    <record><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></record>
  </xsl:template>
</xsl:stylesheet>
