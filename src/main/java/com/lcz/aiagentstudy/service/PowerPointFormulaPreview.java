package com.lcz.aiagentstudy.service;

import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.Locale;

/** 只在渲染副本中采用 PowerPoint 随公式保存的兼容图形。 */
final class PowerPointFormulaPreview {
    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String PPT = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String MATH = "http://schemas.openxmlformats.org/officeDocument/2006/math";

    private PowerPointFormulaPreview() {
    }

    private static NodeList alternatives(XSLFSlide slide) {
        Element root = (Element) slide.getXmlObject().getDomNode();
        return root.getElementsByTagNameNS(MC, "AlternateContent");
    }

    static boolean hasAlternateContent(XSLFSlide slide) {
        return alternatives(slide).getLength() > 0;
    }

    static void apply(XSLFSlide slide) {
        NodeList alternatives = alternatives(slide);
        for (int i = alternatives.getLength() - 1; i >= 0; i--) {
            Element alternative = (Element) alternatives.item(i);
            Element choice = directChild(alternative, MC, "Choice");
            Element fallback = directChild(alternative, MC, "Fallback");
            if (choice == null || fallback == null || !hasEmbeddedImage(fallback)) {
                continue;
            }
            if (choice.getElementsByTagNameNS(MATH, "oMath").getLength() > 0) {
                Node parent = alternative.getParentNode();
                while (fallback.getFirstChild() != null) {
                    parent.insertBefore(fallback.getFirstChild(), alternative);
                }
                parent.removeChild(alternative);
            } else {
                useEquationPicture(alternative, fallback);
            }
        }
    }

    private static void useEquationPicture(Element alternative, Element fallback) {
        Element ole = (Element) fallback.getElementsByTagNameNS(PPT, "oleObj").item(0);
        if (ole == null) {
            return;
        }
        String program = ole.getAttribute("progId").toLowerCase(Locale.ROOT);
        if (!program.startsWith("equation.") && !program.startsWith("mathtype.")) {
            return;
        }
        Element picture = directChild(ole, PPT, "pic");
        Node frame = alternative;
        while (frame instanceof Element && !(PPT.equals(frame.getNamespaceURI())
                && "graphicFrame".equals(frame.getLocalName()))) {
            frame = frame.getParentNode();
        }
        if (!(frame instanceof Element graphicFrame) || picture == null) {
            return;
        }
        Element oldId = (Element) graphicFrame.getElementsByTagNameNS(PPT, "cNvPr").item(0);
        Element newId = (Element) picture.getElementsByTagNameNS(PPT, "cNvPr").item(0);
        if (oldId != null && newId != null) {
            newId.setAttribute("id", oldId.getAttribute("id"));
        }
        graphicFrame.getParentNode().replaceChild(picture, graphicFrame);
    }

    private static boolean hasEmbeddedImage(Element element) {
        NodeList images = element.getElementsByTagNameNS(DRAWING, "blip");
        for (int i = 0; i < images.getLength(); i++) {
            if (((Element) images.item(i)).hasAttributeNS(RELATIONSHIPS, "embed")) {
                return true;
            }
        }
        return false;
    }

    private static Element directChild(Element parent, String namespace, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element child && namespace.equals(child.getNamespaceURI())
                    && name.equals(child.getLocalName())) {
                return child;
            }
        }
        return null;
    }
}
