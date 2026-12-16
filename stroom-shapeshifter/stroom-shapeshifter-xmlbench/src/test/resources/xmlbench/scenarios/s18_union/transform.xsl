<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/audit">
    <edges><xsl:apply-templates select="*"/></edges>
  </xsl:template>
  <xsl:template match="login | logout">
    <edge kind="{name()}" user="{@user}" at="{@at}"/>
  </xsl:template>
  <xsl:template match="*"/>
</xsl:stylesheet>
