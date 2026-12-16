package dev.waypoint.mock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/** The inventory is transient and stays in this native screen, outside the map WebView. */
public final class AppsActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<String,Drawable.ConstantState> icons = new LruCache<>(48);
    private final Rows rows = new Rows();
    private List<AppCatalog.App> all = Collections.emptyList();
    private TextView count, empty;
    private EditText search;
    private RadioGroup filters;
    private int revision;
    private boolean loaded;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.apps);
        count = findViewById(R.id.apps_count);
        empty = findViewById(R.id.apps_empty);
        filters = findViewById(R.id.apps_filters);
        search = findViewById(R.id.apps_search);
        ListView list = findViewById(R.id.apps_list);
        list.setEmptyView(empty);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent,view,position,id) -> inspect(rows.getItem(position)));
        findViewById(R.id.apps_back).setOnClickListener(v -> finish());
        findViewById(R.id.apps_import).setOnClickListener(v ->
            startActivity(new Intent(this,ImportActivity.class)));
        filters.setOnCheckedChangeListener((group,id) -> filter());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) { filter(); }
            @Override public void afterTextChanged(Editable text) {}
        });
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        int request = ++revision;
        worker.execute(() -> {
            try {
                List<AppCatalog.App> results = AppCatalog.list(this);
                runOnUiThread(() -> {
                    if (request != revision || isFinishing()) return;
                    all = results;
                    loaded = true;
                    icons.evictAll();
                    filter();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (request != revision) return;
                    count.setText(R.string.apps_load_error);
                    loaded = false;
                    all = Collections.emptyList();
                    rows.items.clear();
                    rows.notifyDataSetChanged();
                });
            }
        });
    }

    private void filter() {
        if (!loaded) return;
        int filter = filters.getCheckedRadioButtonId();
        String query = search.getText().toString();
        rows.items.clear();
        for (AppCatalog.App app : all) if (app.matches(filter,query)) rows.items.add(app);
        empty.setText(filter == R.id.apps_compatible && query.trim().isEmpty()
            ? R.string.apps_empty_sandbox : R.string.apps_empty);
        count.setText(getString(R.string.apps_count, rows.getCount()));
        rows.notifyDataSetChanged();
    }

    private void inspect(AppCatalog.App app) {
        Uri session = MockService.session();
        int explanation = app.receiver() == null ? R.string.apps_standard_info :
            session == null ? R.string.apps_sandbox_info : R.string.apps_share_info;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle(app.label()).setMessage(app.pkg()+"\n\n"+getString(explanation))
            .setNegativeButton(android.R.string.cancel,null);
        if (app.launcher() != null) {
            dialog.setNeutralButton(R.string.apps_open,(d,i) -> open(app.open()));
        }
        if (app.receiver() != null && session != null) {
            dialog.setPositiveButton(R.string.share,(d,i) -> {
                if (session.equals(MockService.session())) open(app.share(session));
                else Toast.makeText(this,R.string.apps_no_session,Toast.LENGTH_SHORT).show();
            });
        } else if (app.receiver() != null) {
            dialog.setPositiveButton(R.string.back,(d,i) -> finish());
        }
        dialog.show();
    }

    private void open(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this,R.string.apps_failed,Toast.LENGTH_SHORT).show();
            refresh();
        }
    }

    private final class Rows extends BaseAdapter {
        final List<AppCatalog.App> items = new ArrayList<>();
        @Override public int getCount() { return items.size(); }
        @Override public AppCatalog.App getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View row, ViewGroup parent) {
            if (row == null) row = getLayoutInflater().inflate(R.layout.app_row,parent,false);
            AppCatalog.App app = getItem(position);
            ((TextView)row.findViewById(R.id.app_name)).setText(app.label());
            ((TextView)row.findViewById(R.id.app_package)).setText(app.pkg());
            ((TextView)row.findViewById(R.id.app_kind)).setText(
                app.system()?R.string.apps_system:R.string.apps_user);
            row.findViewById(R.id.app_support).setVisibility(app.receiver()==null?View.GONE:View.VISIBLE);
            ImageView icon = row.findViewById(R.id.app_icon);
            icon.setTag(app.pkg());
            Drawable.ConstantState cached = icons.get(app.pkg());
            if (cached != null) icon.setImageDrawable(cached.newDrawable(getResources()));
            else {
                icon.setImageDrawable(getPackageManager().getDefaultActivityIcon());
                int request = revision;
                worker.execute(() -> {
                    try {
                        Drawable image = getPackageManager().getApplicationIcon(app.pkg());
                        if (image == null) return;
                        runOnUiThread(() -> {
                            if (request != revision) return;
                            if (image.getConstantState()!=null) icons.put(app.pkg(),image.getConstantState());
                            if (app.pkg().equals(icon.getTag())) icon.setImageDrawable(image);
                        });
                    } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {}
                });
            }
            return row;
        }
    }

    @Override protected void onDestroy() {
        revision++;
        worker.shutdownNow();
        super.onDestroy();
    }
}
