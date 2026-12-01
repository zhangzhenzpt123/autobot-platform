package com.example.grokbot.deliverable.generator;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextShape;

/**
 * Reads a real .pptx file back into the Markdown deck outline understood by
 * {@link PptxRenderer} ({@code # title}, {@code ---}, {@code ## slide}, bullets and
 * {@code > speaker notes}). Used by the PowerPoint to Markdown conversion.
 */
public final class PptxMarkdownReader {

    private PptxMarkdownReader() {
    }

    public static String toMarkdown(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("PPTX content is empty");
        }
        try (XMLSlideShow presentation = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            List<XSLFSlide> slides = presentation.getSlides();
            if (slides.isEmpty()) {
                throw new IllegalArgumentException("PPTX contains no slides");
            }
            StringBuilder markdown = new StringBuilder();
            for (int index = 0; index < slides.size(); index++) {
                XSLFSlide slide = slides.get(index);
                SlideContent content = readSlide(slide, index == 0);
                String title = content.title().isBlank()
                        ? "第 " + (index + 1) + " 页" : content.title();
                if (index == 0) {
                    markdown.append("# ").append(title).append('\n');
                    if (!content.subtitle().isBlank()) {
                        markdown.append("> ").append(content.subtitle()).append('\n');
                    }
                    appendBullets(markdown, content.bullets());
                } else {
                    markdown.append("\n---\n\n## ").append(title).append('\n');
                    appendBullets(markdown, content.bullets());
                }
                String notes = notes(presentation, slide);
                if (!notes.isBlank()) {
                    markdown.append("\n> ").append(notes).append('\n');
                }
            }
            return markdown.toString().strip() + "\n";
        } catch (IOException error) {
            throw new IllegalArgumentException("Invalid PPTX file: " + error.getMessage(), error);
        }
    }

    private record SlideContent(String title, String subtitle, List<String> bullets) {
        private SlideContent {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }
    }

    private static SlideContent readSlide(XSLFSlide slide, boolean cover) {
        List<XSLFTextShape> shapes = new ArrayList<>();
        for (XSLFShape shape : slide.getShapes()) {
            if (shape instanceof XSLFTextShape textShape) {
                shapes.add(textShape);
            }
        }
        XSLFTextShape placeholderTitle = titlePlaceholder(slide);
        String title = "";
        String subtitle = "";
        List<String> bullets = new ArrayList<>();
        boolean titleSeen = false;
        for (XSLFTextShape shape : shapes) {
            String text = clean(shape.getText());
            if (text.isBlank() || isChrome(text)) {
                continue;
            }
            boolean isTitle = isTitleShape(shape) || (!titleSeen && placeholderTitle == null);
            if (isTitle && !titleSeen) {
                titleSeen = true;
                if (!placeholderTitleText(placeholderTitle).isBlank()) {
                    title = placeholderTitleText(placeholderTitle);
                } else {
                    title = firstLine(text);
                }
                // A cover title box can wrap; keep the remaining lines as bullets.
                List<String> paragraphs = paragraphs(shape);
                for (int i = 1; i < paragraphs.size(); i++) {
                    if (!paragraphs.get(i).isBlank() && !isChrome(paragraphs.get(i))) {
                        bullets.add(paragraphs.get(i));
                    }
                }
                continue;
            }
            if (cover && subtitle.isBlank() && bullets.isEmpty() && isCoverSubtitle(shape)) {
                subtitle = firstLine(text);
                continue;
            }
            for (String paragraph : paragraphs(shape)) {
                if (!paragraph.isBlank() && !isChrome(paragraph)
                        && !"本页要点待补充。".equals(paragraph)) {
                    bullets.add(paragraph);
                }
            }
        }
        if (title.isBlank() && placeholderTitle != null) {
            title = firstLine(clean(placeholderTitle.getText()));
        }
        return new SlideContent(title, subtitle, bullets);
    }

    private static XSLFTextShape titlePlaceholder(XSLFSlide slide) {
        for (Placeholder placeholder : List.of(Placeholder.TITLE, Placeholder.CENTERED_TITLE)) {
            if (slide.getPlaceholder(placeholder) instanceof XSLFTextShape title) {
                return title;
            }
        }
        return null;
    }

    private static boolean isTitleShape(XSLFTextShape shape) {
        return shape.getPlaceholder() == Placeholder.TITLE
                || shape.getPlaceholder() == Placeholder.CENTERED_TITLE;
    }

    private static boolean isCoverSubtitle(XSLFTextShape shape) {
        // The renderer and most decks put the subtitle right below the cover title.
        return shape.getText() != null && shape.getText().length() <= 160;
    }

    private static String placeholderTitleText(XSLFTextShape shape) {
        return shape == null ? "" : firstLine(clean(shape.getText()));
    }

    private static List<String> paragraphs(XSLFTextShape shape) {
        List<String> values = new ArrayList<>();
        for (XSLFTextParagraph paragraph : shape.getTextParagraphs()) {
            String text = clean(paragraph.getText());
            if (!text.isBlank()) {
                values.add(text);
            }
        }
        if (values.isEmpty()) {
            String text = clean(shape.getText());
            if (!text.isBlank()) {
                for (String line : text.split("\n")) {
                    if (!line.isBlank()) {
                        values.add(line.strip());
                    }
                }
            }
        }
        return values;
    }

    private static String notes(XMLSlideShow presentation, XSLFSlide slide) {
        try {
            XSLFNotes notes = presentation.getNotesSlide(slide);
            if (notes == null) {
                return "";
            }
            if (notes.getPlaceholder(Placeholder.BODY) instanceof XSLFTextShape body) {
                String value = String.join(" ", paragraphs(body)).strip();
                return value.contains("Click to edit Master") ? "" : value;
            }
        } catch (RuntimeException ignored) {
            // Notes are optional; never fail the conversion because of them.
        }
        return "";
    }

    private static void appendBullets(StringBuilder markdown, List<String> bullets) {
        if (bullets.isEmpty()) {
            return;
        }
        markdown.append('\n');
        for (String bullet : bullets) {
            markdown.append("- ").append(bullet).append('\n');
        }
    }

    private static boolean isChrome(String text) {
        String value = text.strip();
        return value.matches("(?i)^autobot\\s*[/·\\-:].*")
                || value.equalsIgnoreCase("autobot")
                || value.matches("(?i)^section\\s+\\d{1,3}$")
                || value.matches("^\\d{1,3}$");
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            String value = line.strip();
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String clean(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n').strip();
    }
}
