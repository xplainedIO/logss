import { defineConfig, transformWithOxc } from 'vite'
import react from '@vitejs/plugin-react'

// `npm run build` writes straight into Spring Boot's static folder, so the jar serves the UI on the same port as
// the API. `npm run dev` serves it on :5173 with hot reload and forwards /api to a running logss.
//
// Styles are not handled here: they are compiled by hand with `npm run styles` into public/styles/index.css,
// which Vite copies as it is.

// Components are .js files with JSX in them.
const SOURCE_FILES = /\/src\/.*\.js$/

// Vite only reads JSX in .jsx/.tsx files: it picks the parser from the extension. This turns the JSX in our .js
// files into plain JavaScript first, so everything after it (bundler, React plugin) sees normal JS.
// Hot reload is left to the React plugin, which is pointed at the same files below.
function jsx_in_js() {
  let is_dev = false
  return {
    name: 'jsx_in_js',
    enforce: 'pre',
    configResolved(config) {
      is_dev = config.command === 'serve'
    },
    async transform(code, id) {
      const [file] = id.split('?')
      if (!SOURCE_FILES.test(file) || file.includes('/node_modules/')) return null
      const result = await transformWithOxc(code, file, {
        lang: 'jsx',
        jsx: { runtime: 'automatic', development: is_dev },
      })
      return { code: result.code, map: result.map }
    },
  }
}

export default defineConfig({
  plugins: [jsx_in_js(), react({ include: SOURCE_FILES })],
  // `npm run dev` first scans our files for the packages they import; let that scan read .js as JSX too.
  optimizeDeps: {
    rolldownOptions: {
      moduleTypes: { '.js': 'jsx' },
    },
  },
  build: {
    outDir: '../target/classes/static',
    emptyOutDir: true,
  },
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:4318',
    },
  },
})
