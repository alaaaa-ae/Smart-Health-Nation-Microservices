// Compile the existing Scribe component for the HDE service's Maven resources.
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '..');
const dependencies = path.join(root, 'target/local-preview/node_modules');
const output = path.resolve(root, '../ms-health-data-exchange/p1-portal/target/generated-resources/static/medical-scribe');
fs.mkdirSync(output, {recursive: true});
require(path.join(dependencies, 'esbuild')).buildSync({
  entryPoints: [path.join(__dirname, 'PortalMedicalScribe.jsx')],
  bundle: true, minify: true, nodePaths: [dependencies], outdir: output, loader: {'.png': 'dataurl'},
  define: {'process.env.NODE_ENV': '"production"'}
});
console.log('Medical Scribe compile dans les ressources Maven Health Data Exchange.');
