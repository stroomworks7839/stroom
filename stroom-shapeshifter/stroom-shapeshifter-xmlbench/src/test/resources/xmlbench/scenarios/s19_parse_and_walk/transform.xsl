<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <xsl:variable name="detail" select="parse-xml(payload)"/>
    <event user="{user}" file="{$detail//file}" size="{$detail/detail/size}"/>
  </xsl:template>
</xsl:stylesheet>
