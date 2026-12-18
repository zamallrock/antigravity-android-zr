package com.agy.zr.ui;

import com.agy.zr.BuildConfig;
import com.agy.zr.bridge.ZrAndroidBridge;
import com.agy.zr.core.CoreState;

import org.json.JSONObject;

/** Injects window.__APP_CONFIG__, frozen window.Android, desktopMic, and /zr/bridge.js into index.html. */
public final class AppHtmlInjector {

    private AppHtmlInjector() {
    }

    public static String inject(String html, ZrAndroidBridge bridge) {
        try {
            JSONObject appConfig = new JSONObject();
            appConfig.put("productName", "antigravity-app");
            appConfig.put("csrfToken", CoreState.csrfToken());
            appConfig.put("appVersion", BuildConfig.CORE_VERSION);
            appConfig.put("releaseChannel", "stable");
            appConfig.put("devMode", false);
            appConfig.put("zrAppVersion", bridge.getAppVersion());
            appConfig.put("enginePort", CoreState.port());
            appConfig.put("githubRepo", BuildConfig.GITHUB_REPO);
            appConfig.put("pluginsCatalogUrl", BuildConfig.PLUGINS_CATALOG_URL);

            String nbKey = JSONObject.quote(bridge.bindingName());
            String bTok = JSONObject.quote(bridge.authToken());

            StringBuilder sb = new StringBuilder();
            sb.append("<script>(function(){");
            sb.append("var _nb=window[").append(nbKey).append("];");
            sb.append("var _bt=").append(bTok).append(";");
            sb.append("try{delete window[").append(nbKey).append("];}catch(_e){}");
            sb.append("if(_nb){");
            sb.append("var _api=Object.freeze({");
            sb.append("onUiReady:function(){return _nb.onUiReady(_bt);},");
            sb.append("onUiError:function(m){return _nb.onUiError(_bt,String(m||''));},");
            sb.append("getAppVersion:function(){return _nb.getAppVersion();},");
            sb.append("getTheme:function(){return _nb.getTheme();},");
            sb.append("setTheme:function(m){return _nb.setTheme(_bt,String(m||'dark'));},");
            sb.append("getUpdateStateJson:function(){return _nb.getUpdateStateJson();},");
            sb.append("checkForAppUpdates:function(m){return _nb.checkForAppUpdates(_bt,!!m);},");
            sb.append("applyAppUpdate:function(){return _nb.applyAppUpdate(_bt);},");
            sb.append("openUrl:function(u){return _nb.openUrl(_bt,String(u||''));},");
            sb.append("openAppSettings:function(){return _nb.openAppSettings(_bt);},");
            sb.append("relaunchApp:function(){return _nb.relaunchApp(_bt);},");
            sb.append("getMicAccessStatus:function(){return _nb.getMicAccessStatus();},");
            sb.append("requestMicAccess:function(id){return _nb.requestMicAccess(_bt,String(id||''));},");
            sb.append("exportBackup:function(){return _nb.exportBackup(_bt);},");
            sb.append("requestRestoreBackup:function(){return _nb.requestRestoreBackup(_bt);},");
            sb.append("installMarketplacePlugin:function(n,u){return _nb.installMarketplacePlugin(_bt,String(n||''),String(u||''));},");
            sb.append("fetchPluginsCatalogJson:function(){return _nb.fetchPluginsCatalogJson(_bt);},");
            sb.append("getConfigJson:function(){return _nb.getConfigJson(_bt);}");
            sb.append("});");
            sb.append("try{Object.defineProperty(window,'Android',{value:_api,writable:false,configurable:false});}catch(_e2){window.Android=_api;}");
            sb.append("window.AndroidBridge=window.Android;");
            sb.append("}");
            sb.append("window.__APP_CONFIG__=Object.assign(window.__APP_CONFIG__||{}," ).append(appConfig.toString()).append(");");
            sb.append("window.__zrMicCallbacks={};");
            sb.append("window.__zrResolveMic=function(id,st){var fn=window.__zrMicCallbacks[id];if(fn){delete window.__zrMicCallbacks[id];fn(st);}};");
            sb.append("window.desktopMic={");
            sb.append("getAccessStatus:function(){try{if(window.Android)return Promise.resolve(window.Android.getMicAccessStatus());}catch(e){}return Promise.resolve('prompt');},");
            sb.append("requestAccess:function(){return new Promise(function(resolve){try{if(window.Android){if(window.Android.getMicAccessStatus()==='granted'){resolve('granted');return;}var id='m_'+Date.now()+'_'+Math.random().toString(36).slice(2);window.__zrMicCallbacks[id]=resolve;window.Android.requestMicAccess(id);return;}}catch(e){}resolve('denied');});},");
            sb.append("openSystemPreferences:function(){try{if(window.Android)window.Android.openAppSettings();}catch(e){}return Promise.resolve();}");
            sb.append("};");
            sb.append("})();</script>");
            sb.append("<script src=\"/zr/bridge.js\"></script>");

            int head = html.indexOf("<head>");
            if (head >= 0) {
                int at = head + "<head>".length();
                return html.substring(0, at) + "\n" + sb.toString() + html.substring(at);
            }
            return sb.toString() + html;
        } catch (Throwable ignored) {
            return html;
        }
    }
}
