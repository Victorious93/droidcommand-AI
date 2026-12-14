package ai.droidcommand.fixture.imagesender;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only provider. It never reads a caller-supplied path or grants permission itself. */
public final class FixtureImages extends ContentProvider {
    static final String AUTHORITY = "ai.droidcommand.fixture.imagesender.images";
    static final AtomicInteger TYPED_OPENS = new AtomicInteger();
    static final AtomicInteger OTHER_OPENS = new AtomicInteger();
    static volatile int receiverUid = -1;
    static volatile Uri expectedUri;
    static volatile File fixture;

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/png"; }

    @Override public AssetFileDescriptor openTypedAssetFile(Uri uri, String mime, Bundle options)
            throws FileNotFoundException {
        TYPED_OPENS.incrementAndGet();
        File file = fixture;
        if (file == null || !uri.equals(expectedUri) || !"image/png".equals(mime)
                || Binder.getCallingUid() != receiverUid) {
            throw new FileNotFoundException("Unexpected fixture request");
        }
        return new AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                0, file.length());
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        OTHER_OPENS.incrementAndGet();
        throw new FileNotFoundException("Typed fixture reads only");
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
