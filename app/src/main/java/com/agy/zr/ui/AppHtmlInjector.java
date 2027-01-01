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
            appConfig.put("appLanguage", bridge.getAppLanguage());
            appConfig.put("resolvedLanguage", bridge.getResolvedAppLanguage());
            appConfig.put("locale", bridge.getOfficialLocaleCode());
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
            sb.append("getAppVersion:function(){return _nb.getAppVersion(_bt);},");
            sb.append("getTheme:function(){return _nb.getTheme(_bt);},");
            sb.append("setTheme:function(m){return _nb.setTheme(_bt,String(m||'dark'));},");
            sb.append("getUpdateStateJson:function(){return _nb.getUpdateStateJson(_bt);},");
            sb.append("checkForAppUpdates:function(m){return _nb.checkForAppUpdates(_bt,!!m);},");
            sb.append("applyAppUpdate:function(){return _nb.applyAppUpdate(_bt);},");
            sb.append("openUrl:function(u){return _nb.openUrl(_bt,String(u||''));},");
            sb.append("openAppSettings:function(){return _nb.openAppSettings(_bt);},");
            sb.append("relaunchApp:function(){return _nb.relaunchApp(_bt);},");
            sb.append("getAppLanguage:function(){return _nb.getAppLanguage(_bt);},");
            sb.append("getResolvedAppLanguage:function(){return _nb.getResolvedAppLanguage(_bt);},");
            sb.append("setAppLanguage:function(m){return _nb.setAppLanguage(_bt,String(m||'auto'));},");
            sb.append("getMicAccessStatus:function(){return _nb.getMicAccessStatus(_bt);},");
            sb.append("requestMicAccess:function(id){return _nb.requestMicAccess(_bt,String(id||''));},");
            sb.append("getBackupStateJson:function(){return _nb.getBackupStateJson(_bt);},");
            sb.append("refreshBackupStats:function(f){return _nb.refreshBackupStats(_bt,!!f);},");
            sb.append("setBackupOptions:function(c,s,p){return _nb.setBackupOptions(_bt,!!c,!!s,!!p);},");
            sb.append("exportBackup:function(c,s,p){return arguments.length>=3?_nb.exportBackup(_bt,!!c,!!s,!!p):_nb.exportBackup(_bt);},");
            sb.append("restoreBackup:function(){return _nb.restoreBackup(_bt);},");
            sb.append("requestRestoreBackup:function(){return _nb.requestRestoreBackup(_bt);},");
            sb.append("getPowerSettingsJson:function(){return _nb.getPowerSettingsJson(_bt);},");
            sb.append("setPowerSettings:function(a,s,m){return _nb.setPowerSettings(_bt,!!a,!!s,Number(m)||0);},");
            sb.append("reportAgentActivity:function(){return _nb.reportAgentActivity(_bt);},");
            sb.append("stopCoreAndExit:function(){return _nb.stopCoreAndExit(_bt);},");
            sb.append("notificationsEnabled:function(){return _nb.notificationsEnabled(_bt);},");
            sb.append("postNotification:function(t,b,g){return _nb.postNotification(_bt,String(t||''),String(b||''),String(g||''));},");
            sb.append("cancelNotification:function(g){return _nb.cancelNotification(_bt,String(g||''));},");
            sb.append("installMarketplacePlugin:function(n,u,id,mp,v,sh){return _nb.installMarketplacePluginWithHash(_bt,String(n||''),String(u||''),String(id||''),String(mp||''),String(v||''),String(sh||''));},");
            sb.append("installMarketplacePluginAsync:function(cb,n,u,id,mp,v,sh){return _nb.installMarketplacePluginAsyncWithHash(_bt,String(cb||''),String(n||''),String(u||''),String(id||''),String(mp||''),String(v||''),String(sh||''));},");
            sb.append("fetchPluginsCatalogJson:function(){return _nb.fetchPluginsCatalogJson(_bt);},");
            sb.append("fetchPluginsCatalogAsync:function(cb){return _nb.fetchPluginsCatalogAsync(_bt,String(cb||''));},");
            sb.append("getZrPluginUpdatesJson:function(){return _nb.getZrPluginUpdatesJson(_bt);},");
            sb.append("getZrPluginUpdatesAsync:function(cb){return _nb.getZrPluginUpdatesAsync(_bt,String(cb||''));},");
            sb.append("dismissZrPluginAutoUpdates:function(ids){return _nb.dismissZrPluginAutoUpdates(_bt,String(ids||'[]'));},");
            sb.append("triggerZrPluginAutoUpdate:function(f){return _nb.triggerZrPluginAutoUpdate(_bt,!!f);},");
            sb.append("getConfigJson:function(){return _nb.getConfigJson(_bt);},");
            sb.append("getZrRobotState:function(){return _nb.getZrRobotState(_bt);},");
            sb.append("setZrRobotEnabled:function(e){return _nb.setZrRobotEnabled(_bt,!!e);},");
            sb.append("getZragyState:function(){return _nb.getZragyState(_bt);},");
            sb.append("openZragyLogin:function(){return _nb.openZragyLogin(_bt);},");
            sb.append("importZragyCookies:function(){return _nb.importZragyCookies(_bt);},");
            sb.append("setZragyActiveAccount:function(i){return _nb.setZragyActiveAccount(_bt,String(i||''));},");
            sb.append("removeZragyAccount:function(i){return _nb.removeZragyAccount(_bt,String(i||''));},");
            sb.append("setZragyDefaultRelay:function(e){return _nb.setZragyDefaultRelay(_bt,!!e);}");
            sb.append("});");
            sb.append("try{Object.defineProperty(window,'Android',{value:_api,writable:false,configurable:false});}catch(_e2){window.Android=_api;}");
            sb.append("window.AndroidBridge=window.Android;");
            sb.append("window.__ZR_LANG__=").append(JSONObject.quote(bridge.getAppLanguage())).append(";");
            sb.append("window.__ZR_RESOLVED_LANG__=").append(JSONObject.quote(bridge.getResolvedAppLanguage())).append(";");
            sb.append("}");
            sb.append("window.__APP_CONFIG__=Object.assign(window.__APP_CONFIG__||{}," ).append(appConfig.toString()).append(");");
            sb.append("window.__zrMicCallbacks={};");
            sb.append("window.__zrResolveMic=function(id,st){var fn=window.__zrMicCallbacks[id];if(fn){delete window.__zrMicCallbacks[id];fn(st);}};");
            sb.append("window.__zrAsyncCallbacks={};");
            sb.append("window.__zrResolveAsync=function(id,val){var fn=window.__zrAsyncCallbacks[id];if(fn){delete window.__zrAsyncCallbacks[id];fn(val);}};");
            sb.append("window.desktopMic={");
            sb.append("getAccessStatus:function(){try{if(window.Android)return Promise.resolve(window.Android.getMicAccessStatus());}catch(e){}return Promise.resolve('prompt');},");
            sb.append("requestAccess:function(){return new Promise(function(resolve){try{if(window.Android){if(window.Android.getMicAccessStatus()==='granted'){resolve('granted');return;}var id='m_'+Date.now()+'_'+Math.random().toString(36).slice(2);window.__zrMicCallbacks[id]=resolve;window.Android.requestMicAccess(id);return;}}catch(e){}resolve('denied');});},");
            sb.append("openSystemPreferences:function(){try{if(window.Android)window.Android.openAppSettings();}catch(e){}return Promise.resolve();}");
            sb.append("};");
            sb.append("})();</script>");
            long jsBust = System.currentTimeMillis();
            sb.append("<script src=\"/zr/bridge.js?v=").append(jsBust)
              .append("\"></script><script src=\"/zr/zr_settings.js?v=").append(jsBust)
              .append("\"></script><script src=\"/zr/zr_robot.js?v=").append(jsBust)
              .append("\"></script>");

            java.util.regex.Matcher headMatcher = java.util.regex.Pattern.compile("(?i)<head(?:\\s[^>]*)?>").matcher(html);
            if (headMatcher.find()) {
                int at = headMatcher.end();
                return html.substring(0, at) + "\n" + sb.toString() + html.substring(at);
            }
            return sb.toString() + html;
        } catch (Throwable ignored) {
            return html;
        }
    }
}
