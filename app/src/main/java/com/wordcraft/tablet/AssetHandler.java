package com.wordcraft.tablet;

import android.content.res.AssetManager;
import android.webkit.WebResourceResponse;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.webkit.WebViewAssetLoader;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Serves the APK's assets (the WordCraft web build and the host page) over
 * https://appassets.androidplatform.net/app/..., with the right MIME types: the browser only
 * compiles WebAssembly as it streams in when it is sent as application/wasm.
 */
final class AssetHandler implements WebViewAssetLoader.PathHandler {
    private static final Map<String, String> MIME = new HashMap<>();

    static {
        MIME.put("html", "text/html");
        MIME.put("htm", "text/html");
        MIME.put("js", "text/javascript");
        MIME.put("mjs", "text/javascript");
        MIME.put("wasm", "application/wasm");
        MIME.put("css", "text/css");
        MIME.put("json", "application/json");
        MIME.put("ico", "image/x-icon");
        MIME.put("png", "image/png");
        MIME.put("svg", "image/svg+xml");
        MIME.put("woff2", "font/woff2");
        MIME.put("ttf", "font/ttf");
        MIME.put("otf", "font/otf");
    }

    private final AssetManager assets;

    AssetHandler(AssetManager assets) {
        this.assets = assets;
    }

    @Nullable
    @Override
    public WebResourceResponse handle(@NonNull String path) {
        // No way out of the assets folder.
        if (path.isEmpty() || path.contains("..") || path.startsWith("/")) {
            return notFound();
        }
        try {
            InputStream in = assets.open(path, AssetManager.ACCESS_STREAMING);
            String mime = mimeFor(path);
            String encoding = mime.startsWith("text/") || mime.equals("application/json") ? "utf-8" : null;
            WebResourceResponse response = new WebResourceResponse(mime, encoding, in);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-cache");
            headers.put("Access-Control-Allow-Origin", "https://appassets.androidplatform.net");
            response.setResponseHeaders(headers);
            return response;
        } catch (IOException e) {
            return notFound();
        }
    }

    static String mimeFor(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot >= 0 ? path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        String mime = MIME.get(ext);
        return mime != null ? mime : "application/octet-stream";
    }

    static WebResourceResponse notFound() {
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", null);
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }
}
