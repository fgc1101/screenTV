package com.gc.castscreen.core.http

import android.content.Context
import com.gc.castscreen.core.UpnpConst
import com.gc.castscreen.core.gena.GenaSubscriptionManager
import com.gc.castscreen.core.gena.LastChangeNotifier
import com.gc.castscreen.core.soap.AvTransportHandler
import com.gc.castscreen.core.soap.ConnectionManagerHandler
import com.gc.castscreen.core.soap.RenderingControlHandler
import com.gc.castscreen.core.soap.SoapParser
import com.gc.castscreen.core.soap.SoapResult
import com.gc.castscreen.core.soap.SoapXml
import com.gc.castscreen.util.Logger

/** DMR 的 HTTP 面:设备/服务描述、SOAP 控制、GENA 订阅 的统一路由 */
class DmrHttpServer(
    private val context: Context,
    private val uuid: String,
    private val friendlyName: String,
    private val avtHandler: AvTransportHandler,
    private val rcsHandler: RenderingControlHandler,
    private val cmsHandler: ConnectionManagerHandler,
    private val gena: GenaSubscriptionManager
) {
    private val server = MicroHttpServer(UpnpConst.HTTP_PORT_DEFAULT, ::route)

    val port: Int get() = server.port

    private val scpdCache = HashMap<String, String>()

    fun start() = server.start()

    fun stop() = server.stop()

    private fun route(req: MicroHttpServer.HttpRequest): MicroHttpServer.HttpResponse {
        return when (req.method) {
            "GET", "HEAD" -> handleGet(req)
            "POST" -> handleControl(req)
            "SUBSCRIBE" -> when (req.path) {
                UpnpConst.PATH_EVENT_AVT -> gena.handleSubscribe(LastChangeNotifier.KEY_AVT, req)
                UpnpConst.PATH_EVENT_RCS -> gena.handleSubscribe(LastChangeNotifier.KEY_RCS, req)
                UpnpConst.PATH_EVENT_CMS -> gena.handleSubscribe(LastChangeNotifier.KEY_CMS, req)
                else -> MicroHttpServer.HttpResponse.notFound()
            }
            "UNSUBSCRIBE" -> when (req.path) {
                UpnpConst.PATH_EVENT_AVT -> gena.handleUnsubscribe(LastChangeNotifier.KEY_AVT, req)
                UpnpConst.PATH_EVENT_RCS -> gena.handleUnsubscribe(LastChangeNotifier.KEY_RCS, req)
                UpnpConst.PATH_EVENT_CMS -> gena.handleUnsubscribe(LastChangeNotifier.KEY_CMS, req)
                else -> MicroHttpServer.HttpResponse.notFound()
            }
            else -> MicroHttpServer.HttpResponse.error(405, "Method Not Allowed")
        }
    }

    private fun handleGet(req: MicroHttpServer.HttpRequest): MicroHttpServer.HttpResponse {
        val xml = when (req.path) {
            UpnpConst.PATH_DESCRIPTION, "/" ->
                DeviceDescription.build(uuid, friendlyName)
            UpnpConst.PATH_SCPD_AVT -> scpd("scpd_avtransport.xml")
            UpnpConst.PATH_SCPD_RCS -> scpd("scpd_renderingcontrol.xml")
            UpnpConst.PATH_SCPD_CMS -> scpd("scpd_connectionmanager.xml")
            else -> null
        } ?: return MicroHttpServer.HttpResponse.notFound()
        return MicroHttpServer.HttpResponse.ok("text/xml; charset=\"utf-8\"", xml)
    }

    private fun handleControl(req: MicroHttpServer.HttpRequest): MicroHttpServer.HttpResponse {
        val serviceType = when (req.path) {
            UpnpConst.PATH_CTRL_AVT -> UpnpConst.SERVICE_AVT
            UpnpConst.PATH_CTRL_RCS -> UpnpConst.SERVICE_RCS
            UpnpConst.PATH_CTRL_CMS -> UpnpConst.SERVICE_CMS
            else -> return MicroHttpServer.HttpResponse.notFound()
        }
        val action = SoapParser.parse(req.bodyText(), req.header("soapaction"))
            ?: return soapFault(SoapResult.invalidAction())
        Logger.d("SOAP ${action.name} args=${action.args.keys}")

        val result = try {
            when (serviceType) {
                UpnpConst.SERVICE_AVT -> avtHandler.handle(action)
                UpnpConst.SERVICE_RCS -> rcsHandler.handle(action)
                else -> cmsHandler.handle(action)
            }
        } catch (e: Exception) {
            Logger.e("action ${action.name} failed", e)
            SoapResult.Fault(501, "Action Failed")
        }

        return when (result) {
            is SoapResult.Ok -> MicroHttpServer.HttpResponse.ok(
                SoapXml.CONTENT_TYPE,
                SoapXml.response(serviceType, action.name, result.outArgs),
                mapOf("EXT" to "")
            )
            is SoapResult.Fault -> soapFault(result)
        }
    }

    private fun soapFault(fault: SoapResult): MicroHttpServer.HttpResponse {
        val f = fault as SoapResult.Fault
        return MicroHttpServer.HttpResponse.error(
            500, "Internal Server Error", SoapXml.CONTENT_TYPE, SoapXml.fault(f.code, f.description)
        )
    }

    @Synchronized
    private fun scpd(assetName: String): String? {
        scpdCache[assetName]?.let { return it }
        return try {
            context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
                .also { scpdCache[assetName] = it }
        } catch (e: Exception) {
            Logger.e("read scpd $assetName failed", e)
            null
        }
    }
}
