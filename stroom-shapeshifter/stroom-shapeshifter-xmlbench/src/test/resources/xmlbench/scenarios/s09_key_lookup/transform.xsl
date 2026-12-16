<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:key name="user" match="user" use="@id"/>
  <xsl:template match="/batch">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event user="{user}" dept="{key('user', user)/@dept}"/>
  </xsl:template>
</xsl:stylesheet>
