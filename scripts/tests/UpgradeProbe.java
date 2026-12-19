package penny.probe;

import android.app.Instrumentation;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.File;
import java.nio.file.Files;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

// Runs in the target UID. Only the archived debug build needs unobfuscated symbols.
public final class UpgradeProbe extends Instrumentation {
    private static final String CONNECTION = "rehearsal";
    private static final String VALUE = "synthetic-not-an-access-url";

    @Override public void onCreate(Bundle args) {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            String mode = args.getString("mode");
            if ("seed".equals(mode)) seed(context);
            else if (!"verify".equals(mode)) throw new IllegalArgumentException();
            verify(context);
            result.putString("proof", mode + ":" + android.os.Process.myUid());
            finish(-1, result);
        } catch (Exception failure) {
            result.putString("failure", failure.getClass().getName());
            finish(0, result);
        }
    }

    private void seed(Context context) throws Exception {
        long now = System.currentTimeMillis();
        try (SQLiteDatabase db = context.openOrCreateDatabase("flow_money.db", 0, null)) {
            if (db.getVersion() != 12) throw new IllegalStateException();
            db.beginTransaction();
            try {
                db.execSQL("INSERT INTO simplefin_profile(connectionId,connectedAtEpochMillis,isPaused) VALUES(?,?,1)", new Object[]{CONNECTION, now});
                db.execSQL("INSERT INTO simplefin_accounts VALUES('acct','Checking','USD','Test','10','9',?,?)", new Object[]{now / 1000, now});
                db.execSQL("INSERT OR REPLACE INTO simplefin_identity_state VALUES('stable_v2',1)");
                db.execSQL("INSERT INTO simplefin_ignored_transactions VALUES('ignored',?,?)", new Object[]{now, now});
                db.execSQL("INSERT INTO merchant_rules VALUES('coffee','Food','Cafe')");
                db.execSQL("INSERT INTO place_geocodes VALUES('seattle|wa|us','Seattle','WA','US',47.6,-122.3,?)", new Object[]{now});
                db.execSQL("INSERT INTO transactions(id,occurredAtEpochMillis,merchant,category,note,cents,recurringInterval) VALUES " +
                    "('local-in',?,'Pay','Income','salary',50000,'Monthly'),('local-out',?,'Shop','Other','receipt',-501,NULL)", new Object[]{now, now});
                db.execSQL("INSERT INTO transactions(id,occurredAtEpochMillis,merchant,category,note,cents,source,accountKey,accountName,reviewedAtEpochMillis,providerDescription,merchantOverride,flowKindOverride,locationCity,locationState,locationCountry,transactedAtEpochMillis) VALUES " +
                    "('bank-out',?,'Coffee','Food','memo',-320,'simplefin','acct','Checking',?,'Coffee','Cafe',NULL,'Seattle','WA','US',?)," +
                    "('bank-in',?,'Bonus','Income','',1234,'simplefin','acct','Checking',NULL,'Bonus',NULL,NULL,NULL,NULL,NULL,NULL)," +
                    "('transfer',?,'Card','Other','',-100,'simplefin','acct','Checking',?,'Card',NULL,'TRANSFER',NULL,NULL,NULL,NULL)",
                    new Object[]{now, now, now - 60000, now, now, now});
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
        if (!context.getSharedPreferences("simplefin_schedule", 0).edit().putInt("preferred_sync_hour", 9)
                .putInt("preferred_sync_minute", 15).commit() ||
            !context.getSharedPreferences("gemini_status", 0).edit().putLong("lastRunAt", now)
                .putInt("lastLabeled", 2).putBoolean("lastQueueEmpty", false).putBoolean("lastFailed", false).commit())
            throw new IllegalStateException();
        for (File dir : new File[]{context.getFilesDir(), context.getNoBackupFilesDir()})
            Files.write(new File(dir, "penny-marker").toPath(), new byte[]{12, 34});
        Class<?> store = context.getClassLoader().loadClass("com.dwk.flowmoney.SimpleFinCredentialStore");
        store.getMethod("save", String.class, String.class).invoke(
            store.getConstructor(Context.class).newInstance(context), CONNECTION, VALUE);
    }

    private void verify(Context context) throws Exception {
        File blob = new File(context.getNoBackupFilesDir(), "simplefin_access_url.bin");
        byte[] bytes = Files.readAllBytes(blob.toPath());
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, keys.getKey("flowmoney_simplefin_access_url", null),
            new GCMParameterSpec(128, bytes, 0, 12));
        cipher.updateAAD(blob.getName().getBytes("UTF-8"));
        JSONObject record = new JSONObject(new String(cipher.doFinal(bytes, 12, bytes.length - 12), "UTF-8"));
        if (!VALUE.equals(record.getString("accessUrl")) || !CONNECTION.equals(record.getString("connectionId")) ||
            !"established".equals(record.getString("recordType"))) throw new IllegalStateException();
    }
}
