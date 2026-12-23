package penny.probe;

import android.app.Instrumentation;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

// Runs in the target UID and uses no app symbols, so minified builds work. File names, key
// aliases and AAD mirror SimpleFinCredentialStore and GeminiApiKeyStore.
public final class UpgradeProbe extends Instrumentation {
    private static final String CONNECTION = "rehearsal";
    private static final String VALUE = "synthetic-not-an-access-url";
    private static final String GEMINI_VALUE = "synthetic-not-a-gemini-key";
    private static final String SIMPLEFIN_FILE = "simplefin_access_url.bin";
    private static final String SIMPLEFIN_ALIAS = "flowmoney_simplefin_access_url";
    private static final String GEMINI_FILE = "gemini_api_key.bin";
    private static final String GEMINI_ALIAS = "flowmoney_gemini_api_key";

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
                db.execSQL("INSERT INTO simplefin_profile(id,connectionId,connectedAtEpochMillis,lastSyncAttemptAtEpochMillis,lastSuccessfulSyncAtEpochMillis,lastError,isPaused,automaticSyncsPerDay) VALUES('default',?,?,?,?,'synthetic error',1,2)",
                    new Object[]{CONNECTION, now - 3000, now - 2000, now - 1000});
                db.execSQL("INSERT INTO simplefin_accounts VALUES('acct','Checking','USD','Test Bank','10','9',?,?)", new Object[]{now / 1000, now});
                db.execSQL("INSERT OR REPLACE INTO simplefin_identity_state VALUES('stable_v2',1)");
                db.execSQL("INSERT INTO simplefin_ignored_transactions VALUES('ignored',?,?)", new Object[]{now, now});
                db.execSQL("INSERT INTO merchant_rules VALUES('coffee','Food','Cafe')");
                db.execSQL("INSERT INTO place_geocodes VALUES('seattle|wa|us','Seattle','WA','US',47.6,-122.3,?)", new Object[]{now});
                db.execSQL("INSERT INTO transactions(id,occurredAtEpochMillis,merchant,category,note,cents,recurringInterval) VALUES " +
                    "('local-in',?,'Pay','Income','salary',50000,'Monthly'),('local-out',?,'Shop','Other','receipt',-501,NULL)", new Object[]{now, now});
                db.execSQL("INSERT INTO transactions(id,occurredAtEpochMillis,merchant,category,note,cents,source,accountKey,accountName,reviewedAtEpochMillis,providerDescription,merchantOverride,flowKind,flowKindOverride,locationCity,locationState,locationCountry,transactedAtEpochMillis) VALUES " +
                    "('bank-out',?,'Coffee','Food','memo',-320,'simplefin','acct','Checking',?,'Coffee','Cafe','NORMAL',NULL,'Seattle','WA','US',?)," +
                    "('bank-in',?,'Bonus','Income','',1234,'simplefin','acct','Checking',NULL,'Bonus',NULL,'NORMAL',NULL,NULL,NULL,NULL,NULL)," +
                    "('transfer',?,'Card','Other','',-100,'simplefin','acct','Checking',?,'Card',NULL,'NORMAL','TRANSFER',NULL,NULL,NULL,NULL)",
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
        write(context, SIMPLEFIN_FILE, SIMPLEFIN_ALIAS, new JSONObject().put("recordType", "established")
            .put("connectionId", CONNECTION).put("accessUrl", VALUE).toString());
        write(context, GEMINI_FILE, GEMINI_ALIAS, GEMINI_VALUE);
    }

    private void verify(Context context) throws Exception {
        JSONObject record = new JSONObject(read(context, SIMPLEFIN_FILE, SIMPLEFIN_ALIAS));
        if (!VALUE.equals(record.getString("accessUrl")) || !CONNECTION.equals(record.getString("connectionId")) ||
            !"established".equals(record.getString("recordType")) ||
            !GEMINI_VALUE.equals(read(context, GEMINI_FILE, GEMINI_ALIAS))) throw new IllegalStateException();
    }

    private void write(Context context, String name, String alias, String value) throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, generator.generateKey());
        cipher.updateAAD(name.getBytes("UTF-8"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(cipher.getIV());
        bytes.write(cipher.doFinal(value.getBytes("UTF-8")));
        Files.write(new File(context.getNoBackupFilesDir(), name).toPath(), bytes.toByteArray());
    }

    private String read(Context context, String name, String alias) throws Exception {
        byte[] bytes = Files.readAllBytes(new File(context.getNoBackupFilesDir(), name).toPath());
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, (SecretKey) keys.getKey(alias, null), new GCMParameterSpec(128, bytes, 0, 12));
        cipher.updateAAD(name.getBytes("UTF-8"));
        return new String(cipher.doFinal(bytes, 12, bytes.length - 12), "UTF-8");
    }
}
