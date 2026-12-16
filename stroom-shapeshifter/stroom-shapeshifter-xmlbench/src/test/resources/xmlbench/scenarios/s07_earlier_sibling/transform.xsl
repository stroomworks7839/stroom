<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}" previous="{preceding-sibling::record[1]/user}"/>
  </xsl:template>
</xsl:stylesheet>
