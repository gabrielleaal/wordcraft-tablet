package com.wordcraft.tablet;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Home screen: new document, open from the tablet, and the list of documents (item 1). */
public class MainActivity extends ComponentActivity {
    private static final int ACCENT = Color.rgb(0x2b, 0x47, 0xb5);

    private final List<DocStore.Doc> docs = new ArrayList<>();
    private DocAdapter adapter;
    private TextView empty;

    /** Android's file picker for "Abrir do tablet" (item 2). */
    private final ActivityResultLauncher<String[]> openPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                DocStore.keepAccess(this, uri);
                String name = DocStore.displayName(this, uri);
                DocStore.remember(this, uri, name);
                startActivity(EditorActivity.forUri(this, uri, name));
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        docs.clear();
        docs.addAll(DocStore.list(this));
        adapter.notifyDataSetChanged();
        empty.setVisibility(docs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(0xf3, 0xf4, 0xf8));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(ACCENT);
        header.setPadding(dp(24), dp(16), dp(24), dp(16));

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Button open = button("Abrir do tablet…", false);
        open.setOnClickListener(v -> openPicker.launch(new String[] {
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/msword",
                "application/vnd.oasis.opendocument.text",
                "application/rtf", "text/rtf", "text/plain", "text/markdown", "text/html",
                "application/octet-stream"}));
        header.addView(open);

        Button create = button("Novo documento", true);
        create.setOnClickListener(v -> startActivity(EditorActivity.forNew(this)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(12);
        header.addView(create, lp);
        root.addView(header);

        TextView section = new TextView(this);
        section.setText("Documentos");
        section.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        section.setTypeface(Typeface.DEFAULT_BOLD);
        section.setTextColor(Color.rgb(0x33, 0x33, 0x33));
        section.setPadding(dp(24), dp(20), dp(24), dp(8));
        root.addView(section);

        empty = new TextView(this);
        empty.setText("Nenhum documento ainda.\nToque em \"Novo documento\" ou \"Abrir do tablet…\".");
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        empty.setTextColor(Color.rgb(0x66, 0x66, 0x66));
        empty.setPadding(dp(24), dp(24), dp(24), dp(24));
        root.addView(empty);

        ListView list = new ListView(this);
        list.setDividerHeight(dp(1));
        adapter = new DocAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> openDoc(docs.get(position)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmRemove(docs.get(position));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void openDoc(DocStore.Doc doc) {
        if (doc.isInternal()) {
            startActivity(EditorActivity.forFile(this, doc.file));
        } else {
            startActivity(EditorActivity.forUri(this, doc.uri, doc.name));
        }
    }

    private void confirmRemove(DocStore.Doc doc) {
        if (doc.isInternal()) {
            new AlertDialog.Builder(this)
                    .setTitle("Excluir \"" + doc.name + "\"?")
                    .setMessage("O documento será apagado do app. Isso não pode ser desfeito.")
                    .setPositiveButton("Excluir", (d, w) -> {
                        if (!doc.file.delete()) {
                            Toast.makeText(this, "Não foi possível excluir", Toast.LENGTH_SHORT).show();
                        }
                        refresh();
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Tirar \"" + doc.name + "\" da lista?")
                    .setMessage("O arquivo continua onde está no tablet; só sai desta lista.")
                    .setPositiveButton("Tirar da lista", (d, w) -> {
                        DocStore.forget(this, doc.uri);
                        refresh();
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        }
    }

    private Button button(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(primary ? ACCENT : Color.WHITE);
        b.setBackgroundColor(primary ? Color.WHITE : Color.argb(0x33, 0xff, 0xff, 0xff));
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private final class DocAdapter extends BaseAdapter {
        @Override public int getCount() { return docs.size(); }
        @Override public Object getItem(int position) { return docs.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView name;
            TextView detail;
            if (convertView instanceof LinearLayout) {
                row = (LinearLayout) convertView;
                name = (TextView) row.getChildAt(0);
                detail = (TextView) row.getChildAt(1);
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(24), dp(14), dp(24), dp(14));
                row.setBackgroundColor(Color.WHITE);
                name = new TextView(MainActivity.this);
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                name.setTextColor(Color.rgb(0x22, 0x22, 0x22));
                detail = new TextView(MainActivity.this);
                detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                detail.setTextColor(Color.rgb(0x77, 0x77, 0x77));
                row.addView(name);
                row.addView(detail);
            }
            DocStore.Doc doc = docs.get(position);
            name.setText(doc.name);
            String where = doc.isInternal() ? "No app" : "No tablet";
            String when = doc.modified > 0
                    ? DateFormat.getMediumDateFormat(MainActivity.this).format(new Date(doc.modified)) + " "
                    + DateFormat.getTimeFormat(MainActivity.this).format(new Date(doc.modified))
                    : "";
            detail.setText(where + (when.isEmpty() ? "" : " · " + when));
            return row;
        }
    }
}
