package com.example.ytlite;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Search screen: opens the TV's on-screen keyboard automatically, shows results in a grid. */
public class SearchActivity extends BaseActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText input;
    private TextView searchButton, message;
    private GridView grid;
    private ProgressBar progress;
    private VideoAdapter adapter;

    private String query;
    private String nextToken;
    private boolean loading;
    private int generation;
    private boolean keyboardMissing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        setContentView(R.layout.activity_search);

        input = (EditText) findViewById(R.id.input);
        searchButton = (TextView) findViewById(R.id.search_button);
        message = (TextView) findViewById(R.id.message);
        grid = (GridView) findViewById(R.id.grid);
        progress = (ProgressBar) findViewById(R.id.progress);

        adapter = new VideoAdapter(this);
        grid.setAdapter(adapter);

        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN;
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_GO || enter) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });
        input.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openKeyboard();
            }
        });
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doSearch();
            }
        });
        message.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (keyboardMissing || query == null) {
                    input.requestFocus();
                    openKeyboard();
                } else {
                    doSearch();
                }
            }
        });
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                PlayerActivity.start(SearchActivity.this, new String[]{adapter.getItem(position).id},
                        new String[]{adapter.getItem(position).title},
                        new String[]{adapter.getItem(position).channel == null ? "" : adapter.getItem(position).channel}, 0, false);
            }
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (nextToken != null && !loading && position >= adapter.getCount() - 8) {
                    load(false);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        showHint("Type what you want to watch,\nthen press Search on the keyboard.");
        input.requestFocus();
        openKeyboard();
    }

    private void openKeyboard() {
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) {
                    return;
                }
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    List<InputMethodInfo> enabled = imm == null ? null : imm.getEnabledInputMethodList();
                    if (enabled == null || enabled.isEmpty()) {
                        keyboardMissing = true;
                        showHint("No on-screen keyboard was found on this TV.\n"
                                + "Install a keyboard app (e.g. Gboard) or connect a USB/Bluetooth keyboard.");
                        return;
                    }
                    keyboardMissing = false;
                    input.requestFocus();
                    imm.showSoftInput(input, InputMethodManager.SHOW_FORCED);
                } catch (Throwable t) {
                    Toast.makeText(SearchActivity.this, "Could not open the keyboard.", Toast.LENGTH_LONG).show();
                }
            }
        }, 350);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }

    private void doSearch() {
        String q = input.getText().toString().trim();
        if (q.length() == 0) {
            showHint("Type something to search for first.");
            return;
        }
        hideKeyboard();
        query = q;
        generation++;
        loading = false;
        nextToken = null;
        adapter.clear();
        load(true);
    }

    private void load(final boolean first) {
        if (loading || query == null) {
            return;
        }
        loading = true;
        final int myGen = generation;
        final String q = query;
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
                    page = YouTubeApi.search(SearchActivity.this, q, token);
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
                                showHint(YouTubeApi.friendly(fe));
                            } else {
                                Toast.makeText(SearchActivity.this, YouTubeApi.friendly(fe), Toast.LENGTH_LONG).show();
                            }
                            return;
                        }
                        nextToken = fp.next;
                        adapter.addAll(fp.items);
                        if (adapter.getCount() == 0) {
                            showHint("No results for \"" + q + "\".\nTry other words.");
                        } else {
                            message.setVisibility(View.GONE);
                            grid.setVisibility(View.VISIBLE);
                            if (first) {
                                grid.requestFocus();
                            }
                        }
                    }
                });
            }
        });
    }

    private void showHint(String text) {
        grid.setVisibility(View.INVISIBLE);
        message.setText(text);
        message.setVisibility(View.VISIBLE);
        message.setFocusable(true);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
