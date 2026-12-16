<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/mail">
    <messages><xsl:apply-templates select="message"/></messages>
  </xsl:template>
  <xsl:template match="message">
    <message><xsl:for-each select="*"><field name="{name()}" value="{.}"/></xsl:for-each></message>
  </xsl:template>
</xsl:stylesheet>
