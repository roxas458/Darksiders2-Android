package org.darksiders2.android;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class GameDataScanner {
    private static final int MAX_ENTRIES = 20000;
    private static final int MAX_DEPTH = 64;
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};

    private static final class Node {
        final String id, path;
        final int depth;
        Node(String id, String path, int depth) { this.id=id; this.path=path; this.depth=depth; }
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Scan cancelled");
    }

    private static String hex(byte[] bytes) {
        char[] chars = "0123456789abcdef".toCharArray();
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) { out.append(chars[(b & 255) >>> 4]); out.append(chars[b & 15]); }
        return out.toString();
    }

    static JSONObject scan(ContentResolver resolver, Uri tree, boolean hashFiles) throws Exception {
        ArrayDeque<Node> pending = new ArrayDeque<>();
        pending.add(new Node(DocumentsContract.getTreeDocumentId(tree), "", 0));
        Set<String> visited = new HashSet<>();
        List<JSONObject> files = new ArrayList<>();
        long knownBytes = 0;
        int entries = 0, errors = 0, unknownSizes = 0, nso = 0, windows = 0, containers = 0;
        boolean truncated = false;
        while (!pending.isEmpty() && !truncated) {
            checkCancelled();
            Node node = pending.removeFirst();
            if (!visited.add(node.id)) continue;
            if (node.depth > MAX_DEPTH) { truncated = true; break; }
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, node.id);
            try (Cursor cursor = resolver.query(children, COLUMNS, null, null, null)) {
                if (cursor == null) { errors++; continue; }
                while (cursor.moveToNext()) {
                    checkCancelled();
                    if (++entries > MAX_ENTRIES) { truncated = true; break; }
                    String id = cursor.getString(0);
                    String name = cursor.getString(1);
                    if (id == null || name == null) { errors++; continue; }
                    String path = node.path.isEmpty() ? name : node.path + "/" + name;
                    if (Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                        pending.add(new Node(id, path, node.depth + 1));
                        continue;
                    }
                    long size = cursor.isNull(3) ? -1 : cursor.getLong(3);
                    if (size >= 0) knownBytes += size; else unknownSizes++;
                    JSONObject item = new JSONObject();
                    item.put("path", path);
                    item.put("size", size);
                    try {
                        Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                        try (InputStream in = resolver.openInputStream(file)) {
                            if (in == null) throw new java.io.IOException("No stream");
                            byte[] header = in.readNBytes(NsoHeader.HEADER_SIZE);
                            String format = DataFormat.identify(name, header, header.length);
                            item.put("format", format);
                            if (format.equals("NSO")) {
                                nso++;
                                NsoHeader.Result module=NsoHeader.inspect(header,size);
                                JSONObject details=new JSONObject();
                                details.put("status",module.status);
                                details.put("formatVersion",module.version);
                                details.put("flags",module.flags);
                                details.put("estimatedImageBytes",module.imageBytes);
                                details.put("buildId",module.buildId);
                                details.put("executable",false);
                                item.put("nsoHeader",details);
                            }
                            if (format.startsWith("Windows")) windows++;
                            if (format.startsWith("Container")) containers++;
                            if (hashFiles) {
                                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                                digest.update(header);
                                long actual = header.length;
                                byte[] buffer = new byte[65536];
                                int read;
                                while ((read = in.read(buffer)) != -1) {
                                    checkCancelled();
                                    digest.update(buffer, 0, read);
                                    actual += read;
                                }
                                item.put("sha256", hex(digest.digest()));
                                item.put("bytesRead", actual);
                                if (size >= 0 && size != actual) {
                                    errors++;
                                    item.put("error", "Size changed or incomplete read");
                                }
                            }
                        }
                    } catch (InterruptedIOException e) { throw e; }
                    catch (Exception e) {
                        errors++;
                        item.put("error", e.getClass().getSimpleName());
                    }
                    files.add(item);
                }
            } catch (InterruptedIOException e) { throw e; }
            catch (Exception e) { errors++; }
        }
        checkCancelled();
        files.sort(Comparator.comparing(o -> o.optString("path")));
        JSONObject report = new JSONObject();
        report.put("schema", 2);
        report.put("scannedAt", System.currentTimeMillis());
        report.put("fullHash", hashFiles);
        report.put("fileCount", files.size());
        report.put("knownBytes", knownBytes);
        report.put("unknownSizes", unknownSizes);
        report.put("errors", errors);
        report.put("truncated", truncated);
        report.put("nsoCandidates", nso);
        report.put("windowsCandidates", windows);
        report.put("unsupportedContainers", containers);
        report.put("platformHint", nso > 0 && windows == 0 ? "NSO / Switch candidate" :
                windows > 0 && nso == 0 ? "Windows candidate" : "Unconfirmed");
        report.put("gameIdentity", "Unverified");
        report.put("gameVersion", "Unknown");
        report.put("runtimeReady", false);
        report.put("files", new JSONArray(files));
        return report;
    }
}
