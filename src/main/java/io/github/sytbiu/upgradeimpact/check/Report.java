package io.github.sytbiu.upgradeimpact.check;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.upgradeimpact.check.Issue.Severity;
import io.github.sytbiu.upgradeimpact.scan.Reference.Location;

/**
 * The outcome of checking one upgrade.
 *
 * @param artifact {@code group:artifact}
 * @param fromVersion the version the code uses now
 * @param toVersion the version being considered
 * @param projectClasses how many of the user's classes were scanned
 * @param dependencyReferences how many references in the user's code point into the artifact
 * @param unverifiedReferences references that could not be checked because the lookup needed
 * classes from other libraries
 * @param issues the problems found, most severe first
 */
public record Report(String artifact, String fromVersion, String toVersion, int projectClasses,
		int dependencyReferences, int unverifiedReferences, List<Issue> issues) {

	public Report {
		issues = List.copyOf(issues);
	}

	public long count(Severity severity) {
		return issues.stream().filter(i -> i.severity() == severity).count();
	}

	public boolean hasBreakingChanges() {
		return count(Severity.BREAKING) > 0;
	}

	public String verdict() {
		if (projectClasses == 0) {
			return "No compiled classes were found at the project path, so nothing could be checked.";
		}
		if (dependencyReferences == 0) {
			return "Your code does not reference " + artifact
					+ " directly, so this check found nothing that could break.";
		}
		long breaking = count(Severity.BREAKING);
		if (breaking > 0) {
			return "Upgrading " + artifact + " from " + fromVersion + " to " + toVersion + " breaks " + breaking
					+ (breaking == 1 ? " API your code uses." : " APIs your code uses.");
		}
		long warnings = count(Severity.WARNING);
		if (warnings > 0) {
			return "No breaking changes found, but " + warnings + (warnings == 1 ? " item needs" : " items need")
					+ " a look before upgrading " + artifact + " to " + toVersion + ".";
		}
		return "Every API your code uses from " + artifact + " is still there in " + toVersion + ".";
	}

	/** A Markdown report for people and for the model to read. */
	public String toMarkdown() {
		StringBuilder md = new StringBuilder();
		md.append("## ").append(artifact).append(' ').append(fromVersion).append(" → ").append(toVersion)
			.append("\n\n");
		md.append(verdict()).append("\n\n");
		md.append("- Breaking: ").append(count(Severity.BREAKING)).append('\n');
		md.append("- Warnings: ").append(count(Severity.WARNING)).append('\n');
		md.append("- Newly deprecated: ").append(count(Severity.INFO)).append('\n');
		md.append("- Scanned ").append(projectClasses).append(" classes; ").append(dependencyReferences)
			.append(" references into ").append(artifact);
		if (unverifiedReferences > 0) {
			md.append("; ").append(unverifiedReferences)
				.append(" could not be checked because they go through classes from other libraries");
		}
		md.append("\n");
		for (Severity severity : Severity.values()) {
			List<Issue> group = issues.stream().filter(i -> i.severity() == severity).toList();
			if (group.isEmpty()) {
				continue;
			}
			md.append("\n### ").append(switch (severity) {
				case BREAKING -> "Breaking";
				case WARNING -> "Warnings";
				case INFO -> "Newly deprecated";
			}).append("\n");
			for (Issue issue : group) {
				md.append("\n- **").append(issue.symbol()).append("**: ").append(issue.message());
				if (issue.hint() != null) {
					md.append(' ').append(issue.hint());
				}
				md.append('\n');
				for (Location usage : issue.usages()) {
					md.append("  - used in ").append(usage).append('\n');
				}
				int hidden = issue.usageCount() - issue.usages().size();
				if (hidden > 0) {
					md.append("  - and ").append(hidden).append(hidden == 1 ? " more place\n" : " more places\n");
				}
			}
		}
		return md.toString();
	}

	/** A plain map for structured tool output. */
	public Map<String, Object> toMap() {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("artifact", artifact);
		map.put("fromVersion", fromVersion);
		map.put("toVersion", toVersion);
		map.put("verdict", verdict());
		map.put("breaking", count(Severity.BREAKING));
		map.put("warnings", count(Severity.WARNING));
		map.put("newlyDeprecated", count(Severity.INFO));
		map.put("projectClasses", projectClasses);
		map.put("dependencyReferences", dependencyReferences);
		map.put("unverifiedReferences", unverifiedReferences);
		List<Map<String, Object>> list = new ArrayList<>();
		for (Issue issue : issues) {
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("severity", issue.severity().name());
			item.put("category", issue.category());
			item.put("symbol", issue.symbol());
			item.put("message", issue.message());
			if (issue.hint() != null) {
				item.put("hint", issue.hint());
			}
			item.put("usageCount", issue.usageCount());
			item.put("usages", issue.usages().stream().map(Location::toString).toList());
			list.add(item);
		}
		map.put("issues", list);
		return map;
	}

}
