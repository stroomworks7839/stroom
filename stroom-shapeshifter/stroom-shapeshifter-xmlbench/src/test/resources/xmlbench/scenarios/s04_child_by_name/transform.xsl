<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/records">
    <events><xsl:apply-templates select="record"/></events>
  </xsl:template>
  <xsl:template match="record">
    <event time="{data[@name='time']/@value}" user="{data[@name='user']/@value}" action="{data[@name='action']/@value}"/>
  </xsl:template>
</xsl:stylesheet>
