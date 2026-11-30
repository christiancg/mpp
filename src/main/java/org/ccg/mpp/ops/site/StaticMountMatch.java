package org.ccg.mpp.ops.site;

import java.util.List;
import org.ccg.mpp.data.StaticMountDefinition;

public record StaticMountMatch(StaticMountDefinition mount, List<String> remainder) {
}
