package com.tcpchat.server.transfer;

import com.tcpchat.common.MessageParser;
import com.tcpchat.common.Protocol;
import com.tcpchat.common.model.FilePacket;
import com.tcpchat.common.model.Message;
import com.tcpchat.server.ClientHandlerThread;
import com.tcpchat.server.config.ServerConfig;
import com.tcpchat.server.db.FileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class FileReceiverHandler {
    private static final Logger logger = LoggerFactory.getLogger(FileReceiverHandler.class);
    private static final String UPLOAD_DIR = "uploads";

    private final InputStream in;
    private final OutputStream out;
    private final String clientIp;
    private final FileRepository fileRepo;
    private final ClientHandlerThread parentHandler;

    public FileReceiverHandler(InputStream in, OutputStream out, String clientIp) {
        this(in, out, clientIp, null);
    }

    public FileReceiverHandler(InputStream in, OutputStream out, String clientIp, ClientHandlerThread parentHandler) {
        this.in = in;
        this.out = out;
        this.clientIp = clientIp;
        this.parentHandler = parentHandler;
        this.fileRepo = new FileRepository();
        
        File dir = new File(UPLOAD_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public void receiveFile(String jsonHeader) {
        FilePacket header = MessageParser.parseFilePacket(jsonHeader);
        if (header == null || header.getFileSize() == null) {
            logger.error("Invalid file header from {}", clientIp);
            return;
        }

        String fileName = header.getFileName();
        long fileSize = header.getFileSize();
        String mimeType = header.getMimeType();

        if (!isValidFileRequest(fileName, fileSize)) {
            return;
        }

        String sanitized = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String finalFileName = System.currentTimeMillis() + "_" + sanitized;
        Path uploadRoot = Path.of(UPLOAD_DIR).toAbsolutePath().normalize();
        Path tempPath = uploadRoot.resolve(finalFileName + ".tmp").normalize();
        Path finalPath = uploadRoot.resolve(finalFileName).normalize();
        if (!tempPath.startsWith(uploadRoot) || !finalPath.startsWith(uploadRoot)) {
            sendError("Invalid file path outside upload directory");
            return;
        }

        File saveFile = new File(UPLOAD_DIR, finalFileName);
        logger.info("Receiving file: {} ({} bytes)", fileName, fileSize);

        long recordId = fileRepo.saveFileTransfer(fileName, fileSize, mimeType, saveFile.getPath(), "IN_PROGRESS");

        try {
            Files.createDirectories(uploadRoot);
            try (FileOutputStream fos = new FileOutputStream(tempPath.toFile())) {
                byte[] buffer = new byte[Protocol.CHUNK_SIZE];
                long totalRead = 0;

                while (totalRead < fileSize) {
                    int bytesToRead = (int) Math.min(buffer.length, fileSize - totalRead);
                    int read = in.read(buffer, 0, bytesToRead);

                    if (read == -1) {
                        throw new IOException("Client disconnected unexpectedly during file transfer.");
                    }

                    fos.write(buffer, 0, read);
                    totalRead += read;

                    if (parentHandler != null) {
                        parentHandler.updateLastActiveTime();
                    }
                }

                fos.flush();
            }

            Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING);
            logger.info("File received successfully: {}", saveFile.getPath());

            fileRepo.updateFileTransferStatus(recordId, "SUCCESS");

            FilePacket ack = new FilePacket(Protocol.TYPE_FILE_ACK);
            ack.setFileName(fileName);
            ack.setStatus("OK");
            ack.setSavedPath(saveFile.getPath());
            sendResponse(MessageParser.toJson(ack));

        } catch (IOException e) {
            logger.error("Error receiving file, cleaning up partial file", e);
            try {
                Files.deleteIfExists(tempPath);
            } catch (IOException deleteErr) {
                logger.warn("Failed to delete temp file {}: {}", tempPath, deleteErr.getMessage());
            }
            fileRepo.updateFileTransferStatus(recordId, "FAILED");
            sendError("Error receiving file: " + e.getMessage());
        }
    }

    private boolean isValidFileRequest(String fileName, long fileSize) {
        if (fileName == null || fileName.isBlank()) {
            sendError("Invalid fileName: must not be blank");
            return false;
        }
        if (fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            sendError("Invalid fileName: path separators and '..' are not allowed");
            return false;
        }
        if (fileSize <= 0) {
            sendError("Invalid fileSize: must be greater than 0");
            return false;
        }
        if (fileSize > ServerConfig.MAX_FILE_SIZE) {
            sendError("File too large. Maximum allowed size is " + (ServerConfig.MAX_FILE_SIZE / (1024 * 1024)) + " MB");
            return false;
        }
        return true;
    }

    private void sendError(String errorMsg) {
        Message err = new Message(Protocol.TYPE_ERROR);
        err.setMessage(errorMsg);
        sendResponseQuietly(MessageParser.toJson(err));
    }

    private void sendResponse(String json) throws IOException {
        if (parentHandler != null) {
            parentHandler.sendMessage(json);
        } else {
            out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private void sendResponseQuietly(String json) {
        try {
            sendResponse(json);
        } catch (IOException ignored) {
        }
    }
}
