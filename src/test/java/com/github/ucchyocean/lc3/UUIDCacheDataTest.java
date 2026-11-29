package com.github.ucchyocean.lc3;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.*;

/**
 * UUIDCacheDataのテスト
 */
public class UUIDCacheDataTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File cacheFile() {
        return new File(folder.getRoot(), "uuidcache.yml");
    }

    private File tmpFile() {
        return new File(folder.getRoot(), "uuidcache.yml.tmp");
    }

    @Test
    public void putReturnsWhetherNameChanged() {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        String uuid = UUID.randomUUID().toString();
        assertTrue(data.put(uuid, "Alice"));
        assertFalse(data.put(uuid, "Alice"));
        assertTrue(data.put(uuid, "Alice2"));
        assertEquals("Alice2", data.get(uuid));
    }

    @Test
    public void saveAndReloadKeepsAllEntries() {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        String[] uuids = new String[50];
        for (int i = 0; i < uuids.length; i++) {
            uuids[i] = UUID.randomUUID().toString();
            // 統合版(Floodgate)の名前は先頭に . が付く
            data.put(uuids[i], (i % 10 == 0 ? "." : "") + String.format("Dummy%05d", i));
        }
        data.save();

        UUIDCacheData loaded = new UUIDCacheData(folder.getRoot());
        for (int i = 0; i < uuids.length; i++) {
            assertEquals((i % 10 == 0 ? "." : "") + String.format("Dummy%05d", i), loaded.get(uuids[i]));
        }
        assertFalse(tmpFile().exists());
    }

    @Test
    public void brokenYamlIsNeverOverwritten() throws Exception {
        assertNotOverwritten("a: [\n");
    }

    @Test
    public void nonMapYamlIsNeverOverwritten() throws Exception {
        assertNotOverwritten("- a\n");
    }

    private void assertNotOverwritten(String content) throws Exception {
        Files.writeString(cacheFile().toPath(), content, StandardCharsets.UTF_8);
        byte[] before = Files.readAllBytes(cacheFile().toPath());

        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        assertNull(data.get("a"));
        assertTrue(data.put(UUID.randomUUID().toString(), "Alice"));
        data.save();
        data.requestSave();
        data.shutdown();

        assertArrayEquals(before, Files.readAllBytes(cacheFile().toPath()));
        assertFalse(tmpFile().exists());
    }

    @Test
    public void createsEmptyFileWhenMissing() {
        assertFalse(cacheFile().exists());
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        assertTrue(cacheFile().exists());

        String uuid = UUID.randomUUID().toString();
        data.put(uuid, "Alice");
        data.save();
        assertEquals("Alice", new UUIDCacheData(folder.getRoot()).get(uuid));
    }

    @Test
    public void requestSaveManyTimesWritesLatest() {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        String[] uuids = new String[200];
        for (int i = 0; i < uuids.length; i++) {
            uuids[i] = UUID.randomUUID().toString();
            data.put(uuids[i], "Player" + i);
            data.requestSave();
        }
        data.shutdown();

        UUIDCacheData loaded = new UUIDCacheData(folder.getRoot());
        for (int i = 0; i < uuids.length; i++) {
            assertEquals("Player" + i, loaded.get(uuids[i]));
        }
        assertFalse(tmpFile().exists());
    }

    @Test
    public void requestSaveAfterShutdownDoesNotThrow() {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        data.requestSave();
        data.shutdown();
        data.put(UUID.randomUUID().toString(), "Alice");
        data.requestSave();
        data.shutdown();
    }

    @Test
    public void getUUIDFromNameIgnoresCase() {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        String uuid = UUID.randomUUID().toString();
        data.put(uuid, "Alice");
        assertEquals(uuid, data.getUUIDFromName("alice"));
        assertEquals(uuid, data.getUUIDFromName("ALICE"));
        assertNull(data.getUUIDFromName("Bob"));
        assertNull(data.getUUIDFromName(null));
    }

    @Test
    public void savedFileIsSortedByUuid() throws Exception {
        UUIDCacheData data = new UUIDCacheData(folder.getRoot());
        String[] uuids = {UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString()};
        for (String uuid : uuids) {
            data.put(uuid, "P");
        }
        data.save();
        Arrays.sort(uuids);
        String expected = uuids[0] + ": P\n" + uuids[1] + ": P\n" + uuids[2] + ": P\n";
        assertEquals(expected, Files.readString(cacheFile().toPath(), StandardCharsets.UTF_8));
    }
}
