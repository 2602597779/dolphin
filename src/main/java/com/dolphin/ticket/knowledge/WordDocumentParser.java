package com.dolphin.ticket.knowledge;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.List;

/**
 * Word(.docx)解析:按正文元素顺序抽取段落与表格。
 *
 * <p>表格按行转成 {@code 单元格 | 单元格} 的纯文本,保留列间边界,
 * 避免表格内容粘成一段后无法被分块器/模型理解。旧版 .doc 不在本期范围。
 */
@Component
public class WordDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String filename, String mimeType) {
        if (DocumentParser.hasExtension(filename, "docx")) {
            return true;
        }
        return mimeType != null && mimeType.toLowerCase().contains("wordprocessingml");
    }

    @Override
    public Content parse(byte[] bytes, String filename) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder text = new StringBuilder();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    appendParagraph(text, paragraph.getText());
                } else if (element instanceof XWPFTable table) {
                    appendTable(text, table);
                }
            }
            String result = text.toString().strip();
            if (result.isEmpty()) {
                throw new KnowledgePipelineException("PARSING", "Word 未提取到文本");
            }
            return new Content(result, null);
        } catch (KnowledgePipelineException e) {
            throw e;
        } catch (Exception e) {
            throw new KnowledgePipelineException("PARSING", "Word 解析失败: " + e.getMessage());
        }
    }

    private static void appendParagraph(StringBuilder text, String paragraph) {
        if (paragraph != null && !paragraph.isBlank()) {
            text.append(paragraph.strip()).append('\n');
        }
    }

    private static void appendTable(StringBuilder text, XWPFTable table) {
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = row.getTableCells().stream()
                    .map(XWPFTableCell::getText)
                    .map(cell -> cell == null ? "" : cell.strip())
                    .toList();
            if (cells.stream().anyMatch(cell -> !cell.isEmpty())) {
                text.append(String.join(" | ", cells)).append('\n');
            }
        }
    }

    @Override
    public String format() {
        return "DOCX";
    }
}
