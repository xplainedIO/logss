// Compiles src/styles/index.scss into public/styles/index.css with the sass library.
//
//   npm run styles          compile once
//   npm run styles:watch    compile again whenever a .scss file changes
//
// The compiled file is committed, so building the app (or the jar) does not need to run Sass.

import { compile } from 'sass'
import { mkdirSync, watch, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const styles_dir = join(root, 'src', 'styles')
const input = join(styles_dir, 'index.scss')
const output = join(root, 'public', 'styles', 'index.css')

function build_styles() {
  const started = performance.now()
  try {
    const result = compile(input, { style: 'expanded' })
    mkdirSync(dirname(output), { recursive: true })
    writeFileSync(output, result.css + '\n')
    console.log(`styles: wrote ${short_path(output)} in ${Math.round(performance.now() - started)} ms`)
    return true
  } catch (error) {
    console.error(`styles: ${error.message}`)
    return false
  }
}

function short_path(path) {
  return path.slice(root.length + 1)
}

function watch_styles() {
  let timer
  console.log(`styles: watching ${short_path(styles_dir)}`)
  watch(styles_dir, { recursive: true }, (_event, file) => {
    if (!file?.endsWith('.scss')) return
    // Editors often write a file in several steps; wait for them to finish.
    clearTimeout(timer)
    timer = setTimeout(build_styles, 50)
  })
}

const ok = build_styles()
if (process.argv.includes('--watch')) {
  watch_styles()
} else if (!ok) {
  process.exit(1)
}
