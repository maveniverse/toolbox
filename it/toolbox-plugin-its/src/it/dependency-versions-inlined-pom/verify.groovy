/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
String buildLog = new File(basedir, 'build.log').text
assert !buildLog.contains('ERROR')
// Maven 4 needs no inlining
assert buildLog.contains('needs inlining') || buildLog.contains('No need for inlining')

// the edit must land in the real POM, leaving the Nisse expression alone
String pom = new File(basedir, 'pom.xml').text
assert pom.contains('<version>1.0.0-${nisse.os.name}</version>')
assert !pom.contains('<version>1.0</version>')
assert pom.contains('<version>1.1</version>')
