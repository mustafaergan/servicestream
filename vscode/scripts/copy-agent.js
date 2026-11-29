'use strict';
// Copies the capture agent jars built by the Gradle task agentDist (../build/agent) into ./agent.
const fs = require('fs');
const path = require('path');
const from = path.join(__dirname, '..', '..', 'build', 'agent');
const to = path.join(__dirname, '..', 'agent');
const jars = ['servicestream-agent.jar', 'servicestream-boot.jar', 'servicestream-core.jar', 'byte-buddy.jar'];
for (const jar of jars) {
    if (!fs.existsSync(path.join(from, jar))) {
        console.error('Missing ' + path.join(from, jar) + ' - run "gradlew agentDist" in the repository root first.');
        process.exit(1);
    }
}
fs.mkdirSync(to, { recursive: true });
for (const jar of jars) fs.copyFileSync(path.join(from, jar), path.join(to, jar));
console.log('agent jars copied to ' + to);
