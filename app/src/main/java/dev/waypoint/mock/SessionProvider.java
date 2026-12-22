package dev.waypoint.mock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/** Read-only, non-exported. A chooser grants access to one random URI per sandbox run. */
public final class SessionProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        if (!uri.equals(MockService.session())) throw new SecurityException("Session expired");
        String snapshot = MockService.snapshot();
        if (!uri.equals(MockService.session())) throw new SecurityException("Session expired");
        MatrixCursor result = new MatrixCursor(new String[]{"snapshot"});
        result.addRow(new String[]{snapshot});
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
