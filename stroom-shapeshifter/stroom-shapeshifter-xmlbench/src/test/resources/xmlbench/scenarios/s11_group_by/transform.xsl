<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:template match="/batch">
    <users>
      <xsl:for-each-group select="record" group-by="user">
        <user name="{current-grouping-key()}" records="{count(current-group())}" bytes="{sum(current-group()/bytes)}"/>
      </xsl:for-each-group>
    </users>
  </xsl:template>
</xsl:stylesheet>
