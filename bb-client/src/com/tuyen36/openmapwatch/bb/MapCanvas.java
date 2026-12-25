package com.tuyen36.openmapwatch.bb;

import java.util.Vector;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

/**
 * Màn hình bản đồ 480x360 cho BlackBerry 9800.
 * Vẽ ảnh JPEG nhận từ Android + HUD hướng dẫn rẽ + thanh trạng thái kết nối.
 */
public class MapCanvas extends Canvas {

    private static final int COLOR_BG = 0x0B0F14;
    private static final int COLOR_HUD_BG = 0x0E141B;
    private static final int COLOR_INSTRUCTION = 0xFFD54F;
    private static final int COLOR_DETAIL = 0xFFFFFF;
    private static final int COLOR_FOOTER = 0xECEFF1;
    private static final int COLOR_ATTR = 0x90A4AE;
    private static final int COLOR_STATUS_BORDER = 0x90A4AE;
    private static final String ATTRIBUTION = "\u00A9 OpenStreetMap";

    private final Font instructionFont;
    private final Font detailFont;
    private final Font footerFont;
    private final Font attrFont;
    private final Font statusFont;

    private Image mapImage;
    private String instruction = "";
    private String detail = "";
    private String footer = "";
    private String status = "Chưa kết nối";
    private boolean connected = false;

    public MapCanvas() {
        setFullScreenMode(true);
        instructionFont = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_LARGE);
        detailFont = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        footerFont = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        attrFont = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
        statusFont = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
    }

    public synchronized void setStatus(String text) {
        connected = false;
        status = text == null ? "" : text;
        repaint();
    }

    public synchronized void setConnected(boolean value) {
        connected = value;
        if (value) {
            status = "Đã kết nối — đang chờ bản đồ...";
        }
        repaint();
    }

    public synchronized void setDisconnected(String text) {
        connected = false;
        status = text == null ? "" : text;
        repaint();
    }

    /**
     * Cập nhật một frame mới. image == null nghĩa là Android chưa có ảnh mới:
     * giữ ảnh cũ (nếu đã có) và chỉ cập nhật HUD.
     */
    public synchronized void updateFrame(String ins, String det, String ftr, Image image) {
        instruction = ins == null ? "" : ins;
        detail = det == null ? "" : det;
        footer = ftr == null ? "" : ftr;
        if (image != null) {
            mapImage = image;
        }
        connected = true;
        status = "";
        repaint();
    }

    protected void showNotify() {
        repaint();
    }

    protected void paint(Graphics g) {
        int w = getWidth();
        int h = getHeight();
        Image img;
        String ins;
        String det;
        String ftr;
        String st;
        boolean conn;
        synchronized (this) {
            img = mapImage;
            ins = instruction;
            det = detail;
            ftr = footer;
            st = status;
            conn = connected;
        }

        g.setColor(COLOR_BG);
        g.fillRect(0, 0, w, h);

        if (img != null) {
            // Ảnh Android gửi là 480x360 (4:3). Trên BB 9800:
            // - xoay ngang (trượt bàn phím): canvas 480x360 -> khớp tuyệt đối.
            // - xoay dọc: canvas 360x480 -> căn giữa, cắt 60px mỗi bên (vẫn thấy HUD + bản đồ).
            int x = (w - img.getWidth()) / 2;
            int y = (h - img.getHeight()) / 2;
            g.drawImage(img, x, y, Graphics.TOP | Graphics.LEFT);
        }

        int pad = 8;
        int maxTextWidth = w - pad * 2;
        Vector insLines = wrapText(ins, instructionFont, maxTextWidth, 3);
        Vector detLines = wrapText(det, detailFont, maxTextWidth, 3);

        int topHeight = pad;
        if (insLines.size() > 0) {
            topHeight += insLines.size() * instructionFont.getHeight();
        }
        if (detLines.size() > 0) {
            topHeight += 2 + detLines.size() * detailFont.getHeight();
        }
        topHeight += pad;

        if (insLines.size() > 0 || detLines.size() > 0) {
            g.setColor(COLOR_HUD_BG);
            g.fillRect(0, 0, w, topHeight);
            int y = pad;
            g.setFont(instructionFont);
            g.setColor(COLOR_INSTRUCTION);
            for (int i = 0; i < insLines.size(); i++) {
                g.drawString((String) insLines.elementAt(i), pad, y, Graphics.TOP | Graphics.LEFT);
                y += instructionFont.getHeight();
            }
            if (detLines.size() > 0) {
                y += 2;
                g.setFont(detailFont);
                g.setColor(COLOR_DETAIL);
                for (int i = 0; i < detLines.size(); i++) {
                    g.drawString((String) detLines.elementAt(i), pad, y, Graphics.TOP | Graphics.LEFT);
                    y += detailFont.getHeight();
                }
            }
        }

        int bottomHeight = footerFont.getHeight() + 6;
        g.setColor(COLOR_HUD_BG);
        g.fillRect(0, h - bottomHeight, w, bottomHeight);
        int attrWidth = attrFont.stringWidth(ATTRIBUTION);
        int footerMaxWidth = w - pad * 2 - attrWidth - 6;
        String footerText = fitText(ftr, footerFont, footerMaxWidth);
        g.setFont(footerFont);
        g.setColor(COLOR_FOOTER);
        g.drawString(footerText, pad, h - bottomHeight + 3, Graphics.TOP | Graphics.LEFT);
        g.setFont(attrFont);
        g.setColor(COLOR_ATTR);
        g.drawString(ATTRIBUTION, w - pad - attrWidth, h - bottomHeight + 3, Graphics.TOP | Graphics.LEFT);

        if (!conn || img == null || (st != null && st.length() > 0)) {
            String msg = (st != null && st.length() > 0) ? st : (conn ? "Đang tải bản đồ..." : "Chưa kết nối");
            Vector lines = wrapText(msg, statusFont, w - 48, 4);
            int lineHeight = statusFont.getHeight();
            int boxWidth = 0;
            for (int i = 0; i < lines.size(); i++) {
                int lineWidth = statusFont.stringWidth((String) lines.elementAt(i));
                if (lineWidth > boxWidth) {
                    boxWidth = lineWidth;
                }
            }
            boxWidth += 24;
            int boxHeight = lines.size() * lineHeight + 20;
            int bx = (w - boxWidth) / 2;
            int by = (h - boxHeight) / 2;
            g.setColor(COLOR_HUD_BG);
            g.fillRect(bx, by, boxWidth, boxHeight);
            g.setColor(COLOR_STATUS_BORDER);
            g.drawRect(bx, by, boxWidth - 1, boxHeight - 1);
            g.setFont(statusFont);
            g.setColor(COLOR_DETAIL);
            int ty = by + 10;
            for (int i = 0; i < lines.size(); i++) {
                g.drawString((String) lines.elementAt(i), w / 2, ty, Graphics.TOP | Graphics.HCENTER);
                ty += lineHeight;
            }
        }
    }

    private static String fitText(String text, Font font, int maxWidth) {
        if (text == null || text.length() == 0 || maxWidth <= 0) {
            return "";
        }
        if (font.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        int ellipsisWidth = font.stringWidth(ellipsis);
        if (maxWidth <= ellipsisWidth) {
            return "";
        }
        int end = text.length();
        while (end > 0 && font.substringWidth(text, 0, end) + ellipsisWidth > maxWidth) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }

    private static Vector wrapText(String text, Font font, int maxWidth, int maxLines) {
        Vector lines = new Vector();
        if (text == null || text.length() == 0 || maxWidth <= 0) {
            return lines;
        }
        int start = 0;
        int n = text.length();
        while (start <= n && lines.size() < maxLines) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                end = n;
            }
            String para = text.substring(start, end);
            wrapParagraph(para, font, maxWidth, lines, maxLines);
            if (end >= n) {
                break;
            }
            start = end + 1;
        }
        return lines;
    }

    private static void wrapParagraph(String para, Font font, int maxWidth, Vector lines, int maxLines) {
        int len = para.length();
        int lineStart = 0;
        while (lineStart < len && para.charAt(lineStart) == ' ') {
            lineStart++;
        }
        if (lineStart >= len) {
            if (lines.size() < maxLines) {
                lines.addElement("");
            }
            return;
        }
        int lastSpace = -1;
        int i = lineStart;
        while (i < len && lines.size() < maxLines) {
            char c = para.charAt(i);
            if (c == ' ') {
                lastSpace = i;
            }
            int width = font.substringWidth(para, lineStart, i - lineStart + 1);
            if (width > maxWidth && i > lineStart) {
                int breakAt;
                if (lastSpace > lineStart) {
                    breakAt = lastSpace;
                } else {
                    breakAt = i;
                }
                lines.addElement(para.substring(lineStart, breakAt));
                lineStart = breakAt;
                while (lineStart < len && para.charAt(lineStart) == ' ') {
                    lineStart++;
                }
                i = lineStart;
                lastSpace = -1;
            } else {
                i++;
            }
        }
        if (lineStart < len && lines.size() < maxLines) {
            lines.addElement(para.substring(lineStart));
        }
    }
}
