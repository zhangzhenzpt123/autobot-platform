package com.example.grokbot.deliverable.architecture;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic layout for architecture diagrams.
 *
 * <p>Groups become columns (left-to-right) or rows (top-to-bottom), nodes are stacked inside their
 * zone, and a one-pass barycenter ordering reduces edge crossings. Manual coordinates on nodes are
 * honoured when {@code style.layout=manual}, which makes the JSON directly editable for fine
 * adjustments. The layout feeds both the SVG and the draw.io exporters, so the console preview and
 * the editable diagram stay consistent.
 */
public final class ArchitectureLayout {

    public static final double MARGIN = 40;
    public static final double TOP = 112;
    public static final double NODE_WIDTH = 210;
    public static final double NODE_HEIGHT = 68;
    public static final double NODE_GAP = 22;
    public static final double GROUP_GAP = 48;
    public static final double GROUP_PADDING = 26;
    public static final double GROUP_HEADER = 38;

    private ArchitectureLayout() {
    }

    public record NodeBox(ArchitectureDocument.Node node, ArchitectureDocument.Group group,
            double x, double y, double width, double height) {
    }

    public record GroupBox(String id, String title, double x, double y, double width,
            double height) {
    }

    public record EdgePath(ArchitectureDocument.Edge edge, NodeBox from, NodeBox to,
            String path, double labelX, double labelY, boolean backEdge) {
    }

    public record Layout(double width, double height, List<GroupBox> groups,
            List<NodeBox> nodes, List<EdgePath> edges, Set<String> usedKinds) {
        public Layout {
            groups = groups == null ? List.of() : List.copyOf(groups);
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            edges = edges == null ? List.of() : List.copyOf(edges);
            usedKinds = usedKinds == null ? Set.of()
                    : java.util.Collections.unmodifiableSet(new LinkedHashSet<>(usedKinds));
        }

        public NodeBox node(String id) {
            for (NodeBox box : nodes) {
                if (box.node().id().equals(id)) {
                    return box;
                }
            }
            return null;
        }
    }

    public static Layout compute(ArchitectureDocument document) {
        Map<String, ArchitectureDocument.Group> groupsById = new LinkedHashMap<>();
        for (ArchitectureDocument.Group group : document.groups()) {
            groupsById.put(group.id(), group);
        }
        Map<String, List<ArchitectureDocument.Node>> members = new LinkedHashMap<>();
        for (ArchitectureDocument.Node node : document.nodes()) {
            String groupId = node.group();
            if (groupId.isBlank() || !groupsById.containsKey(groupId)) {
                groupId = "__ungrouped";
            }
            members.computeIfAbsent(groupId, key -> new ArrayList<>()).add(node);
        }
        if (members.containsKey("__ungrouped")) {
            groupsById.put("__ungrouped", new ArchitectureDocument.Group("__ungrouped",
                    "系统组件", "zone", "slate", "未分组的组件"));
        }
        List<String> order = new ArrayList<>();
        for (ArchitectureDocument.Group group : document.groups()) {
            if (members.containsKey(group.id()) && !members.get(group.id()).isEmpty()) {
                order.add(group.id());
            }
        }
        if (members.containsKey("__ungrouped")) {
            order.add("__ungrouped");
        }
        order = orderedByTopology(document, order, members);
        boolean manual = "manual".equalsIgnoreCase(document.style().layout())
                && document.nodes().stream().allMatch(node -> node.x() != null && node.y() != null);
        return manual ? manualLayout(document, groupsById, members)
                : "TB".equalsIgnoreCase(document.style().direction())
                        ? stackedLayout(document, groupsById, order, members)
                        : layeredLayout(document, groupsById, order, members);
    }

    // ------------------------------------------------------------------
    // Auto layout
    // ------------------------------------------------------------------

    private static Layout layeredLayout(ArchitectureDocument document,
            Map<String, ArchitectureDocument.Group> groupsById, List<String> order,
            Map<String, List<ArchitectureDocument.Node>> members) {
        List<GroupBox> groupBoxes = new ArrayList<>();
        Map<String, NodeBox> boxes = new LinkedHashMap<>();
        double x = MARGIN;
        double maxHeight = 0;
        for (String groupId : order) {
            List<ArchitectureDocument.Node> nodes = members.get(groupId);
            double height = GROUP_HEADER + GROUP_PADDING * 2
                    + nodes.size() * NODE_HEIGHT + Math.max(0, nodes.size() - 1) * NODE_GAP;
            double width = NODE_WIDTH + GROUP_PADDING * 2;
            groupBoxes.add(new GroupBox(groupId, groupsById.get(groupId).title(), x, TOP,
                    width, height));
            for (int i = 0; i < nodes.size(); i++) {
                double nodeX = x + GROUP_PADDING;
                double nodeY = TOP + GROUP_HEADER + GROUP_PADDING + i * (NODE_HEIGHT + NODE_GAP);
                boxes.put(nodes.get(i).id(), new NodeBox(nodes.get(i), groupsById.get(groupId),
                        nodeX, nodeY, NODE_WIDTH, NODE_HEIGHT));
            }
            maxHeight = Math.max(maxHeight, height);
            x += width + GROUP_GAP;
        }
        double width = Math.max(640, x - GROUP_GAP + MARGIN);
        double height = TOP + maxHeight + (document.style().showLegend() ? 150 : 60);
        List<EdgePath> edges = edgePaths(document, boxes);
        return new Layout(width, height, groupBoxes, new ArrayList<>(boxes.values()), edges,
                usedKinds(document));
    }

    private static Layout stackedLayout(ArchitectureDocument document,
            Map<String, ArchitectureDocument.Group> groupsById, List<String> order,
            Map<String, List<ArchitectureDocument.Node>> members) {
        List<GroupBox> groupBoxes = new ArrayList<>();
        Map<String, NodeBox> boxes = new LinkedHashMap<>();
        double y = TOP;
        double maxWidth = 0;
        for (String groupId : order) {
            List<ArchitectureDocument.Node> nodes = members.get(groupId);
            double width = GROUP_PADDING * 2 + nodes.size() * NODE_WIDTH
                    + Math.max(0, nodes.size() - 1) * NODE_GAP;
            double height = GROUP_HEADER + GROUP_PADDING * 2 + NODE_HEIGHT;
            groupBoxes.add(new GroupBox(groupId, groupsById.get(groupId).title(), MARGIN, y,
                    width, height));
            for (int i = 0; i < nodes.size(); i++) {
                double nodeX = MARGIN + GROUP_PADDING + i * (NODE_WIDTH + NODE_GAP);
                double nodeY = y + GROUP_HEADER + GROUP_PADDING;
                boxes.put(nodes.get(i).id(), new NodeBox(nodes.get(i), groupsById.get(groupId),
                        nodeX, nodeY, NODE_WIDTH, NODE_HEIGHT));
            }
            maxWidth = Math.max(maxWidth, width);
            y += height + GROUP_GAP;
        }
        double width = Math.max(640, MARGIN * 2 + maxWidth);
        double height = Math.max(360, y - GROUP_GAP + (document.style().showLegend() ? 150 : 60));
        List<EdgePath> edges = edgePaths(document, boxes);
        return new Layout(width, height, groupBoxes, new ArrayList<>(boxes.values()), edges,
                usedKinds(document));
    }

    private static Layout manualLayout(ArchitectureDocument document,
            Map<String, ArchitectureDocument.Group> groupsById,
            Map<String, List<ArchitectureDocument.Node>> members) {
        Map<String, NodeBox> boxes = new LinkedHashMap<>();
        double maxX = 640;
        double maxY = 360;
        for (ArchitectureDocument.Node node : document.nodes()) {
            double x = node.x() == null ? MARGIN : node.x();
            double y = node.y() == null ? TOP : node.y();
            ArchitectureDocument.Group group = groupsById.getOrDefault(node.group(),
                    groupsById.get("__ungrouped"));
            boxes.put(node.id(), new NodeBox(node, group, x, y, NODE_WIDTH, NODE_HEIGHT));
            maxX = Math.max(maxX, x + NODE_WIDTH + MARGIN);
            maxY = Math.max(maxY, y + NODE_HEIGHT + MARGIN);
        }
        List<GroupBox> groupBoxes = new ArrayList<>();
        for (String groupId : members.keySet()) {
            double minX = Double.MAX_VALUE;
            double minY = Double.MAX_VALUE;
            double maxRight = 0;
            double maxBottom = 0;
            for (NodeBox box : boxes.values()) {
                if (!groupId.equals(box.group() == null ? "" : box.group().id())) {
                    continue;
                }
                minX = Math.min(minX, box.x());
                minY = Math.min(minY, box.y());
                maxRight = Math.max(maxRight, box.x() + box.width());
                maxBottom = Math.max(maxBottom, box.y() + box.height());
            }
            if (minX == Double.MAX_VALUE) {
                continue;
            }
            groupBoxes.add(new GroupBox(groupId, groupsById.get(groupId).title(),
                    minX - GROUP_PADDING, minY - GROUP_HEADER - GROUP_PADDING,
                    maxRight - minX + GROUP_PADDING * 2,
                    maxBottom - minY + GROUP_HEADER + GROUP_PADDING * 2));
        }
        maxY += document.style().showLegend() ? 150 : 60;
        return new Layout(maxX, maxY, groupBoxes, new ArrayList<>(boxes.values()),
                edgePaths(document, boxes), usedKinds(document));
    }

    // ------------------------------------------------------------------
    // Crossings / ordering
    // ------------------------------------------------------------------

    private static List<String> orderedByTopology(ArchitectureDocument document,
            List<String> groupOrder, Map<String, List<ArchitectureDocument.Node>> members) {
        Map<String, Integer> groupIndex = new LinkedHashMap<>();
        for (int i = 0; i < groupOrder.size(); i++) {
            groupIndex.put(groupOrder.get(i), i);
        }
        Map<String, ArchitectureDocument.Node> nodesById = document.nodesById();
        Map<String, Integer> nodeGroup = new LinkedHashMap<>();
        for (Map.Entry<String, List<ArchitectureDocument.Node>> entry : members.entrySet()) {
            Integer index = groupIndex.get(entry.getKey());
            if (index == null) {
                continue;
            }
            for (int i = 0; i < entry.getValue().size(); i++) {
                nodeGroup.put(entry.getValue().get(i).id(), index);
            }
        }
        for (int i = 1; i < groupOrder.size(); i++) {
            String groupId = groupOrder.get(i);
            List<ArchitectureDocument.Node> nodes = new ArrayList<>(members.get(groupId));
            Map<String, Double> barycenter = new LinkedHashMap<>();
            for (int index = 0; index < nodes.size(); index++) {
                ArchitectureDocument.Node node = nodes.get(index);
                double sum = 0;
                int count = 0;
                for (ArchitectureDocument.Edge edge : document.edges()) {
                    String other = null;
                    if (edge.from().equals(node.id())) {
                        other = edge.to();
                    } else if (edge.to().equals(node.id())) {
                        other = edge.from();
                    }
                    if (other == null) {
                        continue;
                    }
                    Integer otherGroup = nodeGroup.get(other);
                    if (otherGroup == null || otherGroup >= i) {
                        continue;
                    }
                    List<ArchitectureDocument.Node> previous = members.get(groupOrder.get(otherGroup));
                    int otherIndex = indexOf(previous, other);
                    if (otherIndex >= 0) {
                        sum += otherIndex;
                        count++;
                    }
                }
                barycenter.put(node.id(), count == 0 ? index : sum / count);
            }
            nodes.sort(Comparator.comparingDouble(
                    (ArchitectureDocument.Node node) -> barycenter.get(node.id()))
                    .thenComparingInt(node -> indexOf(members.get(groupId), node.id())));
            members.put(groupId, nodes);
        }
        return groupOrder;
    }

    private static int indexOf(List<ArchitectureDocument.Node> nodes, String id) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // Edges
    // ------------------------------------------------------------------

    private static List<EdgePath> edgePaths(ArchitectureDocument document,
            Map<String, NodeBox> boxes) {
        List<EdgePath> paths = new ArrayList<>();
        boolean vertical = "TB".equalsIgnoreCase(document.style().direction());
        for (ArchitectureDocument.Edge edge : document.edges()) {
            NodeBox from = boxes.get(edge.from());
            NodeBox to = boxes.get(edge.to());
            if (from == null || to == null) {
                continue;
            }
            if (!vertical) {
                boolean sameColumn = Math.abs((from.x() + from.width() / 2)
                        - (to.x() + to.width() / 2)) < 2;
                if (sameColumn) {
                    boolean downward = to.y() > from.y();
                    double cx = from.x() + from.width() / 2;
                    double y1 = downward ? from.y() + from.height() : from.y();
                    double y2 = downward ? to.y() - 12 : to.y() + to.height() + 12;
                    String path = "M " + round(cx) + " " + round(y1) + " L " + round(cx) + " "
                            + round(y2);
                    paths.add(new EdgePath(edge, from, to, path, cx, (y1 + y2) / 2, !downward));
                    continue;
                }
                boolean back = to.x() + to.width() / 2 <= from.x() + from.width() / 2;
                double x1 = back ? from.x() + from.width() / 2 : from.x() + from.width();
                double y1 = back ? from.y() + from.height() : from.y() + from.height() / 2;
                double x2 = back ? to.x() + to.width() / 2 : to.x() - 12;
                double y2 = back ? to.y() + to.height() + 12 : to.y() + to.height() / 2;
                double controlY = Math.max(y1, y2) + Math.max(48, Math.abs(x2 - x1) * 0.12);
                String path = back
                        ? "M " + round(x1) + " " + round(y1) + " C " + round(x1) + " "
                                + round(controlY) + ", " + round(x2) + " " + round(controlY)
                                + ", " + round(x2) + " " + round(y2)
                        : "M " + round(x1) + " " + round(y1) + " C " + round((x1 + x2) / 2) + " "
                                + round(y1) + ", " + round((x1 + x2) / 2) + " " + round(y2)
                                + ", " + round(x2) + " " + round(y2);
                paths.add(new EdgePath(edge, from, to, path, (x1 + x2) / 2,
                        back ? Math.max(y1, y2) + 18 : (y1 + y2) / 2, back));
            } else {
                boolean back = to.y() <= from.y();
                double x1 = back ? from.x() + from.width() : from.x() + from.width() / 2;
                double y1 = back ? from.y() + from.height() / 2 : from.y() + from.height();
                double x2 = back ? to.x() + to.width() : to.x() + to.width() / 2;
                double y2 = back ? to.y() + to.height() / 2 : to.y();
                double controlX = Math.max(x1, x2) + 58;
                String path = back
                        ? "M " + round(x1) + " " + round(y1) + " C " + round(controlX) + " "
                                + round(y1) + ", " + round(controlX) + " " + round(y2) + ", "
                                + round(x2) + " " + round(y2)
                        : "M " + round(x1) + " " + round(y1) + " C " + round(x1) + " "
                                + round((y1 + y2) / 2) + ", " + round(x2) + " "
                                + round((y1 + y2) / 2) + ", " + round(x2) + " " + round(y2);
                paths.add(new EdgePath(edge, from, to, path, (x1 + x2) / 2,
                        (y1 + y2) / 2, back));
            }
        }
        return paths;
    }

    private static Set<String> usedKinds(ArchitectureDocument document) {
        Set<String> kinds = new LinkedHashSet<>();
        for (ArchitectureDocument.Node node : document.nodes()) {
            kinds.add(node.kind());
        }
        return kinds;
    }

    private static double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
