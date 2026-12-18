package io.github.sytbiu.upgradeimpact.bytecode;

import java.util.List;

/** Finds class models by internal name. */
@FunctionalInterface
public interface ClassLookup {

	/** Returns the class, or {@code null} when this lookup does not know it. */
	ClassModel find(String internalName);

	/** A lookup that asks each delegate in order and returns the first hit. */
	static ClassLookup chain(ClassLookup... delegates) {
		List<ClassLookup> list = List.of(delegates);
		return internalName -> {
			for (ClassLookup delegate : list) {
				ClassModel model = delegate.find(internalName);
				if (model != null) {
					return model;
				}
			}
			return null;
		};
	}

}
