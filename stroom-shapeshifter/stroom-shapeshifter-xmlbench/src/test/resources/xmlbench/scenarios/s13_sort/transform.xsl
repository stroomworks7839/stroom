<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/batch">
    <events>
      <xsl:for-each select="record">
        <xsl:sort select="bytes" data-type="number" order="descending"/>
        <event user="{user}" bytes="{bytes}"/>
      </xsl:for-each>
    </events>
  </xsl:template>
</xsl:stylesheet>
