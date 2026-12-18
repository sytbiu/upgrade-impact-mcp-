package io.github.sytbiu.upgradeimpact.scan;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import io.github.sytbiu.upgradeimpact.bytecode.ClassIndex;
import io.github.sytbiu.upgradeimpact.bytecode.TypeNames;
import io.github.sytbiu.upgradeimpact.scan.Reference.Kind;
import io.github.sytbiu.upgradeimpact.scan.Reference.Location;

/**
 * Collects every reference the user's compiled code makes to other classes: the same references
 * the JVM resolves when it links the code.
 *
 * <p>
 * Annotations are not collected: the JVM does not link them, and a missing annotation class is
 * silently ignored at run time.
 */
public final class UsageScanner {

	private UsageScanner() {
	}

	/** The result of scanning a project: its own classes and what they refer to. */
	public record ScanResult(ClassIndex projectClasses, List<Reference> references) {
	}

	/** Scans a jar file or a classes directory (for example {@code target/classes}). */
	public static ScanResult scan(Path path) {
		List<byte[]> classFiles = new ArrayList<>();
		if (Files.isDirectory(path)) {
			try (Stream<Path> files = Files.walk(path)) {
				for (Path file : (Iterable<Path>) files::iterator) {
					String relative = path.relativize(file).toString().replace('\\', '/');
					if (Files.isRegularFile(file) && isScannable(relative)) {
						classFiles.add(Files.readAllBytes(file));
					}
				}
			}
			catch (IOException e) {
				throw new UncheckedIOException("Cannot read classes in " + path + ": " + e.getMessage(), e);
			}
		}
		else if (Files.isRegularFile(path)) {
			try (ZipFile zip = new ZipFile(path.toFile())) {
				Enumeration<? extends ZipEntry> entries = zip.entries();
				while (entries.hasMoreElements()) {
					ZipEntry entry = entries.nextElement();
					if (!entry.isDirectory() && isScannable(entry.getName())) {
						try (InputStream in = zip.getInputStream(entry)) {
							classFiles.add(in.readAllBytes());
						}
					}
				}
			}
			catch (IOException e) {
				throw new UncheckedIOException("Cannot read jar " + path + ": " + e.getMessage(), e);
			}
		}
		else {
			throw new IllegalArgumentException(
					"Project path is not a directory or jar file: " + path + " (build the project first, e.g. target/classes)");
		}
		return scan(classFiles);
	}

	public static ScanResult scan(List<byte[]> classFiles) {
		List<Reference> references = new ArrayList<>();
		List<io.github.sytbiu.upgradeimpact.bytecode.ClassModel> models = new ArrayList<>();
		for (byte[] classFile : classFiles) {
			models.add(io.github.sytbiu.upgradeimpact.bytecode.ClassModelReader.read(classFile));
			new ClassReader(classFile).accept(new ReferenceCollector(references), ClassReader.SKIP_FRAMES);
		}
		return new ScanResult(ClassIndex.of(models), List.copyOf(references));
	}

	private static boolean isScannable(String name) {
		if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
			return false;
		}
		String simple = name.substring(name.lastIndexOf('/') + 1);
		return !simple.equals("module-info.class") && !simple.equals("package-info.class");
	}

	private static final class ReferenceCollector extends ClassVisitor {

		private final List<Reference> out;

		private String className;

		ReferenceCollector(List<Reference> out) {
			super(Opcodes.ASM9);
			this.out = out;
		}

		@Override
		public void visit(int version, int access, String name, String signature, String superName,
				String[] interfaces) {
			className = name;
			Location here = new Location(name, null, -1);
			if (superName != null) {
				out.add(new Reference(Kind.EXTENDS, superName, null, null, false, false, false, here));
			}
			if (interfaces != null) {
				for (String itf : interfaces) {
					out.add(new Reference(Kind.IMPLEMENTS, itf, null, null, false, false, false, here));
				}
			}
		}

		@Override
		public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
			addDescriptorTypes(descriptor, new Location(className, name, -1));
			return null;
		}

		@Override
		public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
				String[] exceptions) {
			if ((access & Opcodes.ACC_SYNTHETIC) != 0 && (access & Opcodes.ACC_BRIDGE) != 0) {
				// Bridges only repeat calls the real method makes.
				return null;
			}
			String memberLabel = memberLabel(name);
			Location declaration = new Location(className, memberLabel, -1);
			addMethodDescriptorTypes(descriptor, declaration);
			if (exceptions != null) {
				for (String exception : exceptions) {
					addType(exception, declaration);
				}
			}
			return new CodeCollector(memberLabel);
		}

		private String memberLabel(String methodName) {
			if ("<init>".equals(methodName)) {
				return "<init>";
			}
			if ("<clinit>".equals(methodName)) {
				return "<clinit>";
			}
			return methodName;
		}

		private void addType(String internalName, Location location) {
			String element = TypeNames.elementInternalName(internalName);
			if (element != null) {
				out.add(Reference.type(element, location));
			}
		}

		private void addDescriptorTypes(String descriptor, Location location) {
			addTypeOf(Type.getType(descriptor), location);
		}

		private void addMethodDescriptorTypes(String descriptor, Location location) {
			for (Type arg : Type.getArgumentTypes(descriptor)) {
				addTypeOf(arg, location);
			}
			addTypeOf(Type.getReturnType(descriptor), location);
		}

		private void addTypeOf(Type type, Location location) {
			Type element = type.getSort() == Type.ARRAY ? type.getElementType() : type;
			if (element.getSort() == Type.OBJECT) {
				out.add(Reference.type(element.getInternalName(), location));
			}
		}

		private final class CodeCollector extends MethodVisitor {

			private final String member;

			private int line = -1;

			CodeCollector(String member) {
				super(Opcodes.ASM9);
				this.member = member;
			}

			private Location here() {
				return new Location(className, member, line);
			}

			@Override
			public void visitLineNumber(int lineNumber, Label start) {
				line = lineNumber;
			}

			@Override
			public void visitTypeInsn(int opcode, String type) {
				addType(type, here());
			}

			@Override
			public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
				addDescriptorTypes(descriptor, here());
			}

			@Override
			public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
				if (type != null) {
					// Try/catch blocks are visited before the code, so no line is known yet.
					addType(type, new Location(className, member, -1));
				}
			}

			@Override
			public void visitLdcInsn(Object value) {
				if (value instanceof Type type) {
					if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) {
						addTypeOf(type, here());
					}
				}
				else if (value instanceof Handle handle) {
					addHandle(handle);
				}
			}

			@Override
			public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
				Location location = here();
				boolean isStatic = opcode == Opcodes.GETSTATIC || opcode == Opcodes.PUTSTATIC;
				boolean write = opcode == Opcodes.PUTFIELD || opcode == Opcodes.PUTSTATIC;
				out.add(new Reference(Kind.FIELD, owner, name, descriptor, isStatic, false, write, location));
				addDescriptorTypes(descriptor, location);
			}

			@Override
			public void visitMethodInsn(int opcode, String owner, String name, String descriptor,
					boolean isInterface) {
				Location location = here();
				if (owner.startsWith("[")) {
					// clone() and friends on an array: only the element type is linked.
					addType(owner, location);
					return;
				}
				out.add(new Reference(Kind.METHOD, owner, name, descriptor, opcode == Opcodes.INVOKESTATIC,
						isInterface, false, location));
				addMethodDescriptorTypes(descriptor, location);
			}

			@Override
			public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap,
					Object... bootstrapArguments) {
				addMethodDescriptorTypes(descriptor, here());
				for (Object argument : bootstrapArguments) {
					if (argument instanceof Handle handle) {
						// Method references such as Foo::bar end up here.
						addHandle(handle);
					}
				}
			}

			private void addHandle(Handle handle) {
				Location location = here();
				String owner = handle.getOwner();
				if (owner.startsWith("[")) {
					addType(owner, location);
					return;
				}
				switch (handle.getTag()) {
					case Opcodes.H_GETFIELD, Opcodes.H_GETSTATIC, Opcodes.H_PUTFIELD, Opcodes.H_PUTSTATIC -> {
						boolean isStatic = handle.getTag() == Opcodes.H_GETSTATIC
								|| handle.getTag() == Opcodes.H_PUTSTATIC;
						boolean write = handle.getTag() == Opcodes.H_PUTFIELD
								|| handle.getTag() == Opcodes.H_PUTSTATIC;
						out.add(new Reference(Kind.FIELD, owner, handle.getName(), handle.getDesc(), isStatic, false,
								write, location));
						addDescriptorTypes(handle.getDesc(), location);
					}
					default -> {
						out.add(new Reference(Kind.METHOD, owner, handle.getName(), handle.getDesc(),
								handle.getTag() == Opcodes.H_INVOKESTATIC, handle.isInterface(), false, location));
						addMethodDescriptorTypes(handle.getDesc(), location);
					}
				}
			}

		}

	}

}
