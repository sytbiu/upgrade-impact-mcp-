package io.github.sytbiu.upgradeimpact.check;

import java.util.List;

import io.github.sytbiu.upgradeimpact.scan.Reference.Location;

/**
 * One problem with the upgrade, with every place in the user's code where it bites.
 *
 * @param severity how bad it is
 * @param category short machine-readable kind, e.g. {@code METHOD_REMOVED}
 * @param symbol the library API involved, in Java spelling
 * @param message what changed, in one sentence
 * @param hint what the library offers instead, or {@code null}
 * @param usages up to the requested number of places in the user's code
 * @param usageCount how many places there are in total
 */
public record Issue(Severity severity, String category, String symbol, String message, String hint,
		List<Location> usages, int usageCount) {

	public Issue {
		usages = List.copyOf(usages);
	}

	public enum Severity {

		/** The code will fail to link or run (and no longer compiles). */
		BREAKING,
		/** Probably wrong after the upgrade, or could not be confirmed. */
		WARNING,
		/** Still works, but the library now marks it as deprecated. */
		INFO

	}

}
