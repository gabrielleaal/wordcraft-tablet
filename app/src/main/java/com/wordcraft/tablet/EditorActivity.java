package com.wordcraft.tablet;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The editor: WordCraft's web build in a WebView, in host mode. WordCraft hands this activity
 * every file it saves; the activity writes it to the document's own file, or asks where to put it
 * (the app's folder, item 1, or anywhere through the Android picker, item 2). Documents from other
 * apps arrive through VIEW/SEND intents (item 4).
 */
public class EditorActivity extends ComponentActivity {
    private static final String TAG = "WordCraft";
    private static final String HOST_URL = "https://appassets.androidplatform.net/app/shell/host.html";

    private static final String EXTRA_FILE = "com.wordcraft.tablet.FILE";
    private static final String EXTRA_URI = "com.wordcraft.tablet.URI";
    private static final String EXTRA_NAME = "com.wordcraft.tablet.NAME";

    static Intent forNew(Context context) {
        return new Intent(context, EditorActivity.class);
    }

    static Intent forFile(Context context, File file) {
        return new Intent(context, EditorActivity.class).putExtra(EXTRA_FILE, file.getAbsolutePath());
    }

    static Intent forUri(Context context, Uri uri, String name) {
        return new Intent(context, EditorActivity.class).putExtra(EXTRA_URI, uri.toString()).putExtra(EXTRA_NAME, name);
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private WebView web;
    private WebViewAssetLoader loader;

    /** Where Save writes: a file in the app's folder or a document elsewhere. Null: not saved yet. */
    private File targetFile;
    private Uri targetUri;
    /** The name WordCraft uses for the document; a Save with this name is the document's own file. */
    private String appName;

    private boolean ready;
    private boolean dirty;

    /** The document waiting to be opened once WordCraft is ready; served at /doc/pending. */
    private final Object pendingLock = new Object();
    private byte[] pendingBytes;
    private String pendingName;

    /** A save waiting for the Android save picker. */
    private byte[] pickBytes;
    private String pickName;
    private boolean pickBecomesDoc;

    private ValueCallback<Uri[]> fileCallback;

    private final ActivityResultLauncher<Intent> savePicker =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onSavePicked);

    private final ActivityResultLauncher<Intent> fileChooser =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData()));
                    fileCallback = null;
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(0xe6, 0xe6, 0xe6));
        // Edge-to-edge: keep WordCraft clear of the status bar, the navigation bar and the keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });

        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        setUpWebView();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                leave();
            }
        });

        loadDocument(getIntent());
        web.loadUrl(HOST_URL);
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    private void setUpWebView() {
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);

        loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/app/", new AssetHandler(getAssets()))
                .addPathHandler("/doc/", path -> "pending".equals(path) ? takePending() : AssetHandler.notFound())
                .build();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if ("appassets.androidplatform.net".equals(url.getHost())) {
                    return false;
                }
                // Links in documents open in the browser, never inside the editor.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (ActivityNotFoundException ignored) {
                    // Nothing can open it.
                }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }

            // WordCraft's own File › Open and Insert › Pictures use the Android picker.
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                try {
                    fileChooser.launch(params.createIntent());
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "AndroidHost");
    }

    // ---- Opening -------------------------------------------------------------------------------

    /** Reads the document this activity was started for, if any, so it opens once WordCraft is ready. */
    private void loadDocument(Intent intent) {
        String path = intent.getStringExtra(EXTRA_FILE);
        String uriText = intent.getStringExtra(EXTRA_URI);
        Uri uri = null;
        boolean writable = false;
        String name;

        if (path != null) {
            File file = new File(path);
            targetFile = file;
            name = file.getName();
            io.execute(() -> {
                try {
                    offer(name, DocStore.readFile(file));
                } catch (IOException e) {
                    failOpen(e);
                }
            });
            appName = name;
            return;
        }

        if (uriText != null) {
            uri = Uri.parse(uriText);
            name = intent.getStringExtra(EXTRA_NAME);
            writable = true;
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) || Intent.ACTION_EDIT.equals(intent.getAction())) {
            uri = intent.getData();
            name = null;
            writable = true;
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = streamOf(intent);
            name = null;
            // A shared copy: Save asks where to put it.
            writable = false;
        } else {
            return; // A new document: WordCraft starts on its File › Home screen.
        }

        if (uri == null) {
            return;
        }
        final Uri source = uri;
        final String knownName = name;
        final boolean canWrite = writable;
        io.execute(() -> {
            String docName = knownName != null ? knownName : DocStore.displayName(this, source);
            try {
                byte[] bytes = DocStore.readUri(this, source);
                main.post(() -> {
                    if (canWrite) {
                        targetUri = source;
                    }
                    appName = docName;
                });
                offer(docName, bytes);
            } catch (IOException e) {
                failOpen(e);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static Uri streamOf(Intent intent) {
        Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        return stream instanceof Uri ? (Uri) stream : null;
    }

    private void offer(String name, byte[] bytes) {
        synchronized (pendingLock) {
            pendingName = name;
            pendingBytes = bytes;
        }
        main.post(this::sendPending);
    }

    private void sendPending() {
        String name;
        synchronized (pendingLock) {
            if (!ready || pendingBytes == null) return;
            name = pendingName;
        }
        web.evaluateJavascript("wcOpen(" + JSONObject.quote(name) + ")", null);
    }

    private WebResourceResponse takePending() {
        byte[] bytes;
        synchronized (pendingLock) {
            bytes = pendingBytes;
            pendingBytes = null;
        }
        if (bytes == null) return AssetHandler.notFound();
        return new WebResourceResponse("application/octet-stream", null, new ByteArrayInputStream(bytes));
    }

    private void failOpen(IOException e) {
        main.post(() -> new AlertDialog.Builder(this)
                .setTitle("Não foi possível abrir o documento")
                .setMessage(String.valueOf(e.getMessage()))
                .setPositiveButton("OK", null)
                .show());
    }

    // ---- Saving --------------------------------------------------------------------------------

    private void onSave(String name, byte[] bytes, boolean saveAs) {
        boolean ownFile = !saveAs && appName != null && name.equals(appName) && (targetFile != null || targetUri != null);
        if (ownFile) {
            File file = targetFile;
            Uri uri = targetUri;
            io.execute(() -> {
                try {
                    if (file != null) {
                        DocStore.writeFile(file, bytes);
                    } else {
                        DocStore.writeUri(this, uri, bytes);
                        DocStore.remember(this, uri, name);
                    }
                    toast("Salvo");
                } catch (IOException e) {
                    // Opened from another app that only lets us read: ask where to save instead.
                    main.post(() -> askWhere(name, bytes, true, "Não dá para salvar no arquivo original. Onde salvar?"));
                }
            });
            return;
        }
        // Save As, a first save, or an export (PDF, PNG...): `saveAs` says whether the file becomes the document's.
        askWhere(name, bytes, saveAs || !isExport(name), null);
    }

    /** PDF, PNG, Markdown and plain-text exports are copies; the document stays the same file. */
    private boolean isExport(String name) {
        if (appName == null) return false;
        return !extension(name).equals(extension(appName));
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot).toLowerCase(java.util.Locale.ROOT) : "";
    }

    private void askWhere(String name, byte[] bytes, boolean becomesDoc, String message) {
        String[] choices = {"Meus documentos (no app)", "Escolher local no tablet…"};
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(message != null ? message : "Salvar \"" + name + "\" em:")
                .setItems(choices, (d, which) -> {
                    if (which == 0) {
                        saveInApp(name, bytes, becomesDoc);
                    } else {
                        pickBytes = bytes;
                        pickName = name;
                        pickBecomesDoc = becomesDoc;
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(DocStore.mimeFor(name))
                                .putExtra(Intent.EXTRA_TITLE, name);
                        try {
                            savePicker.launch(intent);
                        } catch (ActivityNotFoundException e) {
                            pickBytes = null;
                            toast("Seletor de arquivos indisponível; salvando no app");
                            saveInApp(name, bytes, becomesDoc);
                        }
                    }
                })
                .setNegativeButton("Cancelar", (d, w) -> toast("Não foi salvo"));
        b.setOnCancelListener(d -> toast("Não foi salvo"));
        b.show();
    }

    private void saveInApp(String name, byte[] bytes, boolean becomesDoc) {
        // Saving the same document again in the app overwrites its own file; anything else gets a free name.
        File file = becomesDoc && targetFile != null && targetFile.getName().equals(DocStore.cleanName(name))
                ? targetFile
                : DocStore.freeFile(this, name);
        io.execute(() -> {
            try {
                DocStore.writeFile(file, bytes);
                main.post(() -> {
                    if (becomesDoc) {
                        targetFile = file;
                        targetUri = null;
                        appName = name;
                    }
                });
                toast("Salvo em Meus documentos: " + file.getName());
            } catch (IOException e) {
                toast("Erro ao salvar: " + e.getMessage());
            }
        });
    }

    private void onSavePicked(ActivityResult result) {
        byte[] bytes = pickBytes;
        String name = pickName;
        boolean becomesDoc = pickBecomesDoc;
        pickBytes = null;
        pickName = null;
        Uri uri = result.getData() != null ? result.getData().getData() : null;
        if (result.getResultCode() != RESULT_OK || uri == null || bytes == null) {
            toast("Não foi salvo");
            return;
        }
        io.execute(() -> {
            try {
                DocStore.writeUri(this, uri, bytes);
                DocStore.keepAccess(this, uri);
                String shown = DocStore.displayName(this, uri);
                DocStore.remember(this, uri, shown);
                main.post(() -> {
                    if (becomesDoc) {
                        targetUri = uri;
                        targetFile = null;
                        // WordCraft keeps the name it asked for (the picker may have shown
                        // another), and its next Save carries that name.
                        appName = name;
                    }
                });
                toast("Salvo: " + shown);
            } catch (IOException e) {
                toast("Erro ao salvar: " + e.getMessage());
            }
        });
    }

    // ---- Leaving -------------------------------------------------------------------------------

    private void leave() {
        if (!dirty) {
            finish();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Sair sem salvar?")
                .setMessage("Há alterações que ainda não foram salvas. Para salvar, use Arquivo › Salvar.")
                .setPositiveButton("Sair sem salvar", (d, w) -> finish())
                .setNegativeButton("Continuar editando", null)
                .show();
    }

    private void toast(String text) {
        main.post(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        if (web != null) {
            web.removeJavascriptInterface("AndroidHost");
            web.destroy();
        }
        super.onDestroy();
    }

    /** Calls from the host page (assets/shell/host.html). They arrive on a WebView thread. */
    private final class Bridge {
        @JavascriptInterface
        public void onReady() {
            main.post(() -> {
                ready = true;
                sendPending();
            });
        }

        @JavascriptInterface
        public void onSave(String name, String base64, boolean saveAs) {
            byte[] bytes;
            try {
                bytes = Base64.decode(base64, Base64.DEFAULT);
            } catch (IllegalArgumentException e) {
                toast("Erro ao salvar: dados inválidos");
                return;
            }
            String clean = DocStore.cleanName(name);
            main.post(() -> EditorActivity.this.onSave(clean, bytes, saveAs));
        }

        @JavascriptInterface
        public void onDirty(boolean value) {
            main.post(() -> dirty = value);
        }

        @JavascriptInterface
        public void onFailed(String error) {
            Log.w(TAG, "WordCraft: " + error);
            main.post(() -> new AlertDialog.Builder(EditorActivity.this)
                    .setTitle("O " + getString(R.string.app_name) + " encontrou um problema")
                    .setMessage(error)
                    .setPositiveButton("OK", null)
                    .show());
        }
    }
}
