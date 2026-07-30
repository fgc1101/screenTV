package com.gc.castscreen.core.http

import com.gc.castscreen.core.UpnpConst
import com.gc.castscreen.util.XmlUtils

/** 生成根设备描述 XML。LOCATION 指向此文档,手机端据此拿到控制/事件地址 */
object DeviceDescription {

    fun build(uuid: String, friendlyName: String): String {
        val name = XmlUtils.escape(friendlyName)
        return """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
  <specVersion>
    <major>1</major>
    <minor>0</minor>
  </specVersion>
  <device>
    <deviceType>${UpnpConst.DEVICE_TYPE}</deviceType>
    <friendlyName>$name</friendlyName>
    <manufacturer>GCCast</manufacturer>
    <manufacturerURL>https://example.com</manufacturerURL>
    <modelDescription>GCCast DLNA Media Renderer</modelDescription>
    <modelName>GCCast</modelName>
    <modelNumber>1.0</modelNumber>
    <modelURL>https://example.com</modelURL>
    <UDN>uuid:$uuid</UDN>
    <dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>
    <serviceList>
      <service>
        <serviceType>${UpnpConst.SERVICE_AVT}</serviceType>
        <serviceId>${UpnpConst.SID_AVT}</serviceId>
        <SCPDURL>${UpnpConst.PATH_SCPD_AVT}</SCPDURL>
        <controlURL>${UpnpConst.PATH_CTRL_AVT}</controlURL>
        <eventSubURL>${UpnpConst.PATH_EVENT_AVT}</eventSubURL>
      </service>
      <service>
        <serviceType>${UpnpConst.SERVICE_RCS}</serviceType>
        <serviceId>${UpnpConst.SID_RCS}</serviceId>
        <SCPDURL>${UpnpConst.PATH_SCPD_RCS}</SCPDURL>
        <controlURL>${UpnpConst.PATH_CTRL_RCS}</controlURL>
        <eventSubURL>${UpnpConst.PATH_EVENT_RCS}</eventSubURL>
      </service>
      <service>
        <serviceType>${UpnpConst.SERVICE_CMS}</serviceType>
        <serviceId>${UpnpConst.SID_CMS}</serviceId>
        <SCPDURL>${UpnpConst.PATH_SCPD_CMS}</SCPDURL>
        <controlURL>${UpnpConst.PATH_CTRL_CMS}</controlURL>
        <eventSubURL>${UpnpConst.PATH_EVENT_CMS}</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>
"""
    }
}
