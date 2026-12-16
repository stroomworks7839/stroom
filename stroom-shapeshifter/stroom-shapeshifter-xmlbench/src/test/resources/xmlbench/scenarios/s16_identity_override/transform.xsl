<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="node() | @*">
    <xsl:copy><xsl:apply-templates select="node() | @*"/></xsl:copy>
  </xsl:template>
  <xsl:template match="Device">
    <Device>
      <xsl:copy-of select="IPAddress"/>
      <xsl:if test="Data[@Name='FileNo']/@Value">
        <Location><xsl:value-of select="concat('room-', Data[@Name='FileNo']/@Value)"/></Location>
      </xsl:if>
    </Device>
  </xsl:template>
</xsl:stylesheet>
