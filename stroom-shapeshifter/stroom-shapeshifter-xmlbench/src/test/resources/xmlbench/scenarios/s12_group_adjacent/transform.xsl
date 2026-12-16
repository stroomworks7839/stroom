<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/log">
    <runs>
      <xsl:for-each-group select="line" group-adjacent="level">
        <run level="{current-grouping-key()}" lines="{count(current-group())}" text="{string-join(current-group()/msg, ' ')}"/>
      </xsl:for-each-group>
    </runs>
  </xsl:template>
</xsl:stylesheet>
