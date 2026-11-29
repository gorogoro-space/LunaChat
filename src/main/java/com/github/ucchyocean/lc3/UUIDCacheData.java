/*
 * @author     ucchy
 * @license    LGPLv3
 * @copyright  Copyright ucchy 2020
 */
package com.github.ucchyocean.lc3;

import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * UUIDのキャッシュデータを管理するクラス
 *
 * @author ucchy
 */
public final class UUIDCacheData {

    private static final String FILE_NAME = "uuidcache.yml";
    private final File dataFolder;
    // キャッシュデータ key=UUID文字列、value=プレイヤー名(非同期のチャットの処理からも読むので ConcurrentHashMap にする)
    private volatile Map<String, String> cache = new ConcurrentHashMap<>();
    // 読み込みに失敗したときは、既存の記録を消さないよう保存しない
    private volatile boolean loadFailed = false;
    // 書き込み予約が既にあれば、追加の予約をしない
    private final AtomicBoolean savePending = new AtomicBoolean(false);
    // 保存を行う専用の書き込みスレッド(初めて requestSave() が呼ばれたときに作る)
    private ExecutorService writer;

    /**
     * コンストラクタ
     *
     * @param dataFolder プラグインのデータ格納フォルダ
     */
    public UUIDCacheData(File dataFolder) {
        this.dataFolder = dataFolder;
        reload();
    }

    /**
     * キャッシュデータを読み込む
     */
    public void reload() {
        File file = new File(dataFolder, FILE_NAME);
        Map<String, String> loaded = new ConcurrentHashMap<>();
        if (!file.exists() || file.length() == 0) {
            cache = loaded;
            loadFailed = false;
            if (!file.exists()) {
                // キャッシュファイルがまだ無いなら、からファイルを作成しておく。
                save();
            }
            return;
        }
        try (Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            Object data = new Yaml().load(reader);
            if (!(data instanceof Map<?, ?> map)) {
                throw new IOException("Top level is not a map.");
            }
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    loaded.put(e.getKey().toString(), e.getValue().toString());
                }
            }
            cache = loaded;
            loadFailed = false;
        } catch (Exception e) {
            cache = loaded;
            loadFailed = true;
            log(Level.SEVERE, "uuidcache.yml を読み込めなかったため、UUID キャッシュの保存を止めます", e);
        }
    }

    /**
     * 書き込みスレッドでキャッシュデータをファイルに保存する(メインスレッドを止めない)
     */
    public void requestSave() {
        if (loadFailed) return;
        synchronized (this) {
            if (writer == null) {
                writer = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "LunaChat-UUIDCache-writer");
                    t.setDaemon(true);
                    return t;
                });
            }
            if (writer.isShutdown()) return;
            if (savePending.compareAndSet(false, true)) {
                writer.execute(() -> {
                    savePending.set(false);
                    save();
                });
            }
        }
    }

    /**
     * キャッシュデータをファイルに保存する(呼んだスレッドで保存する)
     */
    public void save() {
        if (loadFailed) return;
        File file = new File(dataFolder, FILE_NAME);
        File tmp = new File(dataFolder, FILE_NAME + ".tmp");
        try {
            String data = new Yaml().dumpAsMap(new TreeMap<>(cache));
            Files.writeString(tmp.toPath(), data, StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            log(Level.WARNING, "uuidcache.yml を保存できませんでした", e);
        }
    }

    /**
     * 書き込みスレッドを止め、予約済みの書き込みが終わるまで待つ
     */
    public void shutdown() {
        ExecutorService w;
        synchronized (this) {
            w = writer;
        }
        if (w == null) return;
        w.shutdown();
        // 待ち切れなかった場合に同期で書き直すと、書き込みスレッドと同じ一時ファイルを奪い合うので行わない
        try {
            if (!w.awaitTermination(30, TimeUnit.SECONDS)) {
                log(Level.WARNING, "uuidcache.yml の保存が30秒以内に終わりませんでした", null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Bukkit モードではプラグインのロガーに出す。それ以外(Standalone)は今までどおり標準エラーに出す
    private static void log(Level level, String message, @Nullable Throwable e) {
        if (LunaChat.getMode() == LunaChatMode.BUKKIT && LunaChat.getPlugin() instanceof LunaChatBukkit plugin) {
            plugin.getLogger().log(level, message, e);
        } else {
            System.err.println(message);
            if (e != null) e.printStackTrace();
        }
    }

    /**
     * プレイヤーのUUIDとプレイヤー名を追加する。
     *
     * @param uuid UUID
     * @param name プレイヤー名
     * @return 新しく追加されたか、名前が変わったら true
     */
    public boolean put(String uuid, String name) {
        return !name.equals(cache.put(uuid, name));
    }

    /**
     * プレイヤーのUUIDからプレイヤー名を取得する。
     *
     * @param uuid UUID
     * @return プレイヤー名（キャッシュされていない場合はnullが返される）
     */
    public @Nullable String get(String uuid) {
        return cache.get(uuid);
    }

    /**
     * プレイヤー名からUUIDを取得する
     *
     * @param name プレイヤー名
     * @return UUID（キャッシュされていない場合はnullが返される）
     */
    public @Nullable String getUUIDFromName(String name) {
        if (name == null) return null;
        for (Map.Entry<String, String> e : cache.entrySet()) {
            if (name.equalsIgnoreCase(e.getValue())) {
                return e.getKey();
            }
        }
        return null;
    }
}
