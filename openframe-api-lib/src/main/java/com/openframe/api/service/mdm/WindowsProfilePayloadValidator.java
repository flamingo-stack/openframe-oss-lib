package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.traversal.DocumentTraversal;
import org.w3c.dom.traversal.NodeFilter;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.commons.lang3.StringUtils.EMPTY;

/** Checks that a Windows settings file can be sent as a custom configuration profile. */
@Component
public class WindowsProfilePayloadValidator {

    public static final int MAX_PROFILE_BYTES = 1_572_864;
    private static final Set<String> OPERATIONS = Set.of("Add", "Replace");
    private static final Set<String> SYNCML_COMMANDS = Set.of("Add", "Replace", "Atomic", "Exec");
    private static final Set<String> LOCATION_ELEMENT = Set.of("LocURI");
    private static final Pattern XML_PROLOG = Pattern.compile("^<\\?xml\\s+[^?]+\\?>");
    private static final String PROCESSING_INSTRUCTIONS_ERROR =
            "Windows profiles cannot contain XML processing instructions or an XML declaration";
    private static final Pattern BITLOCKER_PATH = Pattern.compile("(?:^|/)bitlocker(?:/|\\?|$)");
    private static final Pattern WINDOWS_UPDATE_PATH = Pattern.compile("/vendor/msft/policy/config/update(?:/|\\?|$)");
    private static final Pattern FLEET_VARIABLE = Pattern.compile("\\$FLEET_VAR_\\w+|\\$\\{FLEET_VAR_\\w+}");
    private static final String FLEET_SECRET_PREFIX = "FLEET_SECRET_";

    public void validate(String payload) {
        settings(payload);
    }

    public static List<String> readLocUris(String payload) {
        return elements(parse(payload)).stream()
                .flatMap(operation -> items(operation).stream())
                .map(WindowsProfilePayloadValidator::locUriElement)
                .map(Element::getTextContent)
                .map(String::strip)
                .toList();
    }

    public List<Setting> settings(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new BadRequestException("Enter a Windows SyncML profile");
        }
        if (payload.getBytes(UTF_8).length > MAX_PROFILE_BYTES) {
            throw new BadRequestException("Windows profiles must be no larger than 1.5 MiB");
        }
        boolean usesFleetVariables = payload.contains(FLEET_SECRET_PREFIX) || FLEET_VARIABLE.matcher(payload).find();
        if (usesFleetVariables) {
            throw new BadRequestException("Custom Windows profiles cannot use Fleet variables or secrets");
        }
        Element root = parse(payload);
        List<Element> operations = elements(root);
        if (operations.isEmpty()) {
            throw new BadRequestException("A profile must contain at least one Add or Replace command");
        }
        List<Setting> settings = operations.stream().flatMap(operation -> settings(operation).stream()).toList();
        if (countElements(root, SYNCML_COMMANDS) != operations.size()) {
            throw new BadRequestException("Each Windows profile command must be a top-level Add or Replace");
        }
        if (countElements(root, LOCATION_ELEMENT) != settings.size()) {
            throw new BadRequestException("Each LocURI must be inside an Item's Target");
        }
        return settings;
    }

    private static long countElements(Element root, Set<String> names) {
        var descendants = root.getElementsByTagName("*");
        return IntStream.range(0, descendants.getLength())
                .mapToObj(index -> descendants.item(index).getNodeName())
                .map(name -> name.substring(name.indexOf(':') + 1))
                .filter(names::contains)
                .count();
    }

    private static List<Setting> settings(Element operation) {
        if (!OPERATIONS.contains(operation.getTagName())) {
            throw new BadRequestException("Windows profiles support only Add or Replace commands");
        }
        List<Element> items = items(operation);
        if (items.isEmpty()) {
            throw new BadRequestException("Each Windows profile command requires an Item");
        }
        return items.stream().map(WindowsProfilePayloadValidator::setting).toList();
    }

    private static Setting setting(Element item) {
        Element locUri = locUriElement(item);
        if (locUri.getElementsByTagName("*").getLength() != 0 || countTextNodes(locUri) > 1) {
            throw new BadRequestException("A Target LocURI must contain one uninterrupted path");
        }
        String location = locUri.getTextContent().strip();
        Element data = requiredElement(item, "Data");
        if (location.isEmpty()) {
            throw new BadRequestException("A Target LocURI cannot be blank");
        }
        String decoded = decodedLocation(location);
        boolean validPath = decoded.startsWith("./") && !decoded.contains("../") && !decoded.endsWith("/..");
        if (!validPath) {
            throw new BadRequestException("A Target LocURI must begin with ./ and cannot contain parent paths");
        }
        if (BITLOCKER_PATH.matcher(decoded).find()) {
            throw new BadRequestException("Configure BitLocker through the built-in Disk encryption profile");
        }
        if (WINDOWS_UPDATE_PATH.matcher(decoded).find()) {
            throw new BadRequestException("Custom Windows profiles cannot set Windows Update policies");
        }
        return new Setting(location, data.getTextContent());
    }

    private static List<Element> items(Element operation) {
        return elements(operation).stream().filter(element -> element.getTagName().equals("Item")).toList();
    }

    private static Element locUriElement(Element item) {
        return requiredElement(requiredElement(item, "Target"), "LocURI");
    }

    private static long countTextNodes(Element element) {
        var children = element.getChildNodes();
        return IntStream.range(0, children.getLength())
                .map(index -> children.item(index).getNodeType())
                .filter(type -> type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE)
                .count();
    }

    private static String decodedLocation(String location) {
        try {
            return URLDecoder.decode(location, UTF_8).replace('\\', '/').toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalidEncoding) {
            throw new BadRequestException("Invalid encoding in a Target LocURI");
        }
    }

    private static Element requiredElement(Element parent, String name) {
        List<Element> matches = elements(parent).stream().filter(element -> element.getTagName().equals(name)).toList();
        if (matches.size() != 1) {
            throw new BadRequestException("A Windows profile item requires exactly one " + name);
        }
        return matches.getFirst();
    }

    private static List<Element> elements(Element parent) {
        List<Element> children = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            addElement(node, children);
        }
        return children;
    }

    private static void addElement(Node node, List<Element> children) {
        if (node instanceof Element element) {
            children.add(element);
        } else if (node.getNodeType() == Node.TEXT_NODE && !node.getTextContent().isBlank()) {
            throw new BadRequestException("Unexpected text in a Windows profile command");
        }
    }

    private static Element parse(String payload) {
        String fragment = payload.stripLeading();
        if (fragment.startsWith("\uFEFF")) {
            fragment = fragment.substring(1).stripLeading();
        }
        if (XML_PROLOG.matcher(fragment).lookingAt()) {
            throw new BadRequestException(PROCESSING_INSTRUCTIONS_ERROR);
        }
        var input = new InputSource(new StringReader("<profile>" + fragment + "</profile>"));
        Document document;
        try {
            document = secureBuilder().parse(input);
        } catch (IOException | SAXException invalidPayload) {
            throw new BadRequestException("Invalid Windows SyncML XML");
        } catch (ParserConfigurationException failure) {
            throw new IllegalStateException("Could not configure the Windows SyncML parser", failure);
        }
        var instructions = ((DocumentTraversal) document).createNodeIterator(document,
                NodeFilter.SHOW_PROCESSING_INSTRUCTION, null, false);
        if (instructions.nextNode() != null) {
            throw new BadRequestException(PROCESSING_INSTRUCTIONS_ERROR);
        }
        return document.getDocumentElement();
    }

    private static DocumentBuilder secureBuilder() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, EMPTY);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, EMPTY);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        return builder;
    }

    /** A configuration path and the value a Windows profile sends for it. */
    public record Setting(String locUri, String value) {}
}
