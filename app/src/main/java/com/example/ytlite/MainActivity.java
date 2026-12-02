package com.example.ytlite;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/** Home screen: Videos / Shorts tabs plus a Search button. */
public class MainActivity extends BaseActivity {
    private static final int TAB_VIDEOS = 0;
    private static final int TAB_SHORTS = 1;

    private int tab = TAB_VIDEOS;
    private TextView tabVideos, tabShorts, tabSearch, message;
    private GridView grid;
    private ProgressBar progress;
    private VideoAdapter adapter;

    private String nextToken;
    private boolean loading;
    private int generation;
    private int errorKind;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tabVideos = (TextView) findViewById(R.id.tab_videos);
        tabShorts = (TextView) findViewById(R.id.tab_shorts);
        tabSearch = (TextView) findViewById(R.id.tab_search);
        message = (TextView) findViewById(R.id.message);
        grid = (GridView) findViewById(R.id.grid);
        progress = (ProgressBar) findViewById(R.id.progress);

        adapter = new VideoAdapter(this);
        grid.setAdapter(adapter);

        tabVideos.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(TAB_VIDEOS);
            }
        });
        tabShorts.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(TAB_SHORTS);
            }
        });
        tabSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SearchActivity.class));
            }
        });
        message.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (errorKind == YouTubeApi.NO_KEY || errorKind == YouTubeApi.BAD_KEY) {
                    showKeyDialog();
                } else {
                    selectTab(tab);
                }
            }
        });

        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                PlayerActivity.start(MainActivity.this, adapter.ids(), adapter.titles(), position,
                        tab == TAB_SHORTS);
            }
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                // Load the next page when the user gets near the end of the list.
                if (nextToken != null && !loading && position >= adapter.getCount() - 8) {
                    load(false);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        selectTab(TAB_VIDEOS);
    }

    private void selectTab(int t) {
        tab = t;
        generation++;
        loading = false;
        nextToken = null;
        boolean shorts = t == TAB_SHORTS;
        tabVideos.setActivated(!shorts);
        tabShorts.setActivated(shorts);
        adapter.setShorts(shorts);
        adapter.clear();
        grid.setNumColumns(shorts ? 5 : 4);
        grid.setNextFocusUpId(shorts ? R.id.tab_shorts : R.id.tab_videos);
        load(true);
    }

    private void load(final boolean first) {
        if (loading) {
            return;
        }
        loading = true;
        final int myGen = generation;
        final int myTab = tab;
        final String token = first ? null : nextToken;
        if (first) {
            grid.setVisibility(View.INVISIBLE);
            message.setVisibility(View.GONE);
            progress.setVisibility(View.VISIBLE);
        }
        LiteApp.get().io.execute(new Runnable() {
            @Override
            public void run() {
                YouTubeApi.Page page = null;
                YouTubeApi.ApiException error = null;
                try {
                    page = myTab == TAB_SHORTS
                            ? YouTubeApi.shorts(MainActivity.this, token)
                            : YouTubeApi.popular(MainActivity.this, token);
                } catch (YouTubeApi.ApiException e) {
                    error = e;
                } catch (Throwable t) {
                    error = new YouTubeApi.ApiException(YouTubeApi.SERVER, String.valueOf(t));
                }
                final YouTubeApi.Page fp = page;
                final YouTubeApi.ApiException fe = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || myGen != generation) {
                            return;
                        }
                        loading = false;
                        progress.setVisibility(View.GONE);
                        if (fe != null) {
                            if (first || adapter.getCount() == 0) {
                                showMessage(YouTubeApi.friendly(fe), fe.kind);
                            } else {
                                Toast.makeText(MainActivity.this, YouTubeApi.friendly(fe), Toast.LENGTH_LONG).show();
                            }
                            return;
                        }
                        nextToken = fp.next;
                        adapter.addAll(fp.items);
                        if (adapter.getCount() == 0) {
                            showMessage("No videos found.\nPress OK to try again.", 0);
                        } else {
                            message.setVisibility(View.GONE);
                            grid.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        });
    }

    private void showMessage(String text, int kind) {
        errorKind = kind;
        grid.setVisibility(View.INVISIBLE);
        message.setText(text);
        message.setVisibility(View.VISIBLE);
        message.setFocusable(true);
        message.requestFocus();
    }

    private void showKeyDialog() {
        final EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setText(Config.apiKey(this));
        et.setHint("Paste your YouTube Data API key");
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle("YouTube API key")
                .setView(et)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Config.setApiKey(MainActivity.this, et.getText().toString());
                        selectTab(tab);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showKeyDialog();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
