package com.tcpchat.client.gui;

import com.tcpchat.client.ClientConnection;
import com.tcpchat.client.MessageListener;
import com.tcpchat.common.crypto.CaesarCipher;
import com.tcpchat.common.model.FilePacket;
import com.tcpchat.common.model.Message;
import com.tcpchat.common.model.TextResult;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;

public class ChatWindow extends JFrame implements MessageListener {
    private JTextPane chatPane;
    private StringBuilder chatHtml;
    private JTextField txtInput;
    private JTextField txtKey;
    private JProgressBar progressBar;
    private FrequencyTablePanel freqPanel;

    private ClientConnection connection;

    public ChatWindow(ClientConnection connection, String ip, int port) {
        this.connection = connection;

        setTitle("Caesar Chat Client - " + ip + ":" + port);
        setSize(850, 550);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        
        JPanel contentPane = new JPanel(new BorderLayout(10, 10));
        contentPane.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
        setContentPane(contentPane);

        initComponents();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                connection.close();
            }
        });
    }

    private void initComponents() {
        
        chatHtml = new StringBuilder();
        chatHtml.append("<html><body style='font-family:\"Segoe UI\",Inter,sans-serif; font-size: 13px; padding: 5px; margin: 0;'>");

        
        chatPane = new JTextPane();
        chatPane.setContentType("text/html");
        chatPane.setEditable(false);
        chatPane.setText(chatHtml.toString() + "</body></html>");
        
        JScrollPane scrollChat = new JScrollPane(chatPane);
        scrollChat.setBorder(BorderFactory.createLineBorder(new Color(200, 200, 200)));
        add(scrollChat, BorderLayout.CENTER);

        
        freqPanel = new FrequencyTablePanel();
        add(freqPanel, BorderLayout.EAST);

        
        JPanel bottomPanel = new JPanel(new BorderLayout());

        JPanel inputPanel = new JPanel(new BorderLayout(10, 10));
        inputPanel.setBorder(BorderFactory.createEmptyBorder(10, 0, 5, 0));
        
        JPanel keyPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        keyPanel.add(new JLabel("Caesar Key (1-25): "));
        txtKey = new JTextField("7", 5);
        txtKey.setHorizontalAlignment(JTextField.CENTER);
        keyPanel.add(txtKey);
        inputPanel.add(keyPanel, BorderLayout.WEST);

        txtInput = new JTextField();
        txtInput.addActionListener(e -> sendText());
        inputPanel.add(txtInput, BorderLayout.CENTER);

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        
        JButton btnSendFile = new JButton("Send File");
        btnSendFile.setCursor(new Cursor(Cursor.HAND_CURSOR));
        btnSendFile.addActionListener(e -> sendFile());

        JButton btnSend = new JButton("Send Text");
        btnSend.setCursor(new Cursor(Cursor.HAND_CURSOR));
        btnSend.setBackground(new Color(0, 122, 204));
        btnSend.setForeground(Color.WHITE);
        btnSend.addActionListener(e -> sendText());
        
        btnPanel.add(btnSendFile);
        btnPanel.add(btnSend);
        inputPanel.add(btnPanel, BorderLayout.EAST);

        bottomPanel.add(inputPanel, BorderLayout.NORTH);

        
        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        bottomPanel.add(progressBar, BorderLayout.SOUTH);

        add(bottomPanel, BorderLayout.SOUTH);
    }

    private void sendText() {
        String text = txtInput.getText().trim();
        String keyStr = txtKey.getText().trim();

        if (text.isEmpty()) return;

        if (connection.isSendingFile()) {
            JOptionPane.showMessageDialog(this, "A file transfer is in progress. Please wait until it completes.", "Notice", JOptionPane.WARNING_MESSAGE);
            return;
        }

        try {
            int key = Integer.parseInt(keyStr);
            if (key < 1 || key > 25) {
                throw new NumberFormatException();
            }

            
            connection.sendKeyExchange(key);

            
            String cipher = CaesarCipher.encrypt(text, key);
            connection.sendText(cipher);

            appendHtmlChat("<b>Me (Plain):</b>", text, "#005a9e"); 
            appendHtmlChat("<b>Me (Cipher):</b>", cipher, "#0078d4"); 
            txtInput.setText("");

        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(this, "Caesar key must be an integer between 1 and 25.", "Error", JOptionPane.ERROR_MESSAGE);
        } catch (IOException e) {
            appendHtmlChat("<b>System Error:</b>", e.getMessage(), "#d13438"); 
        }
    }

    private void sendFile() {
        if (connection.isSendingFile()) {
            JOptionPane.showMessageDialog(this, "A file transfer is already in progress.", "Notice", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JFileChooser fileChooser = new JFileChooser();
        if (fileChooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            progressBar.setVisible(true);
            progressBar.setValue(0);

            
            SwingWorker<Void, Integer> worker = new SwingWorker<>() {
                @Override
                protected Void doInBackground() throws Exception {
                    connection.sendFile(file, percent -> {
                        publish(percent);
                    });
                    return null;
                }

                @Override
                protected void process(java.util.List<Integer> chunks) {
                    int lastPercent = chunks.get(chunks.size() - 1);
                    progressBar.setValue(lastPercent);
                }

                @Override
                protected void done() {
                    progressBar.setVisible(false);
                    try {
                        get(); 
                        appendHtmlChat("<b>System:</b>", "File " + file.getName() + " sent successfully, waiting for response...", "#107c10"); 
                    } catch (Exception e) {
                        appendHtmlChat("<b>File Send Error:</b>", e.getMessage(), "#d13438"); 
                    }
                }
            };
            worker.execute();
        }
    }

    private String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void appendHtmlChat(String prefix, String message, String color) {
        String safeMsg = escapeHtml(message);
        chatHtml.append("<div style='margin-bottom: 5px; color: ").append(color).append(";'>")
                .append(prefix).append(" ").append(safeMsg)
                .append("</div>");
        
        chatPane.setText(chatHtml.toString() + "</body></html>");
        chatPane.setCaretPosition(chatPane.getDocument().getLength());
    }

    

    @Override
    public void onTextResultReceived(TextResult result) {
        if (result == null) return;
        if (Boolean.TRUE.equals(result.getBroadcast())) {
            String senderLabel = (result.getSender() != null && !result.getSender().isBlank())
                    ? escapeHtml(result.getSender())
                    : "Other Client";
            if (result.getCipherText() != null && !result.getCipherText().isBlank()) {
                String keySuffix = result.getKey() != null ? " [K=" + result.getKey() + "]" : "";
                appendHtmlChat("<b>" + senderLabel + " (Cipher" + keySuffix + "):</b>", result.getCipherText(), "#8764b8");
            }
            appendHtmlChat("<b>" + senderLabel + " (Plain):</b>", result.getPlainText(), "#6b21a8");
        } else {
            appendHtmlChat("<b>Server (Plain):</b>", result.getPlainText(), "#107c10");
        }
        freqPanel.updateFrequency(result.getFrequency());
    }

    @Override
    public void onFileAckReceived(FilePacket ack) {
        if ("OK".equals(ack.getStatus())) {
            appendHtmlChat("<b>Server:</b>", "File saved at " + ack.getSavedPath(), "#107c10"); 
        } else {
            appendHtmlChat("<b>Server (File Error):</b>", ack.getStatus(), "#d13438"); 
        }
    }

    @Override
    public void onErrorReceived(Message error) {
        appendHtmlChat("<b>Server (Error):</b>", error.getMessage(), "#d13438"); 
        JOptionPane.showMessageDialog(this, error.getMessage(), "Server Error", JOptionPane.ERROR_MESSAGE);
    }

    @Override
    public void onDisconnected() {
        appendHtmlChat("<b>System:</b>", "--- Disconnected from server ---", "#a80000"); 
        txtInput.setEnabled(false);
    }
}
