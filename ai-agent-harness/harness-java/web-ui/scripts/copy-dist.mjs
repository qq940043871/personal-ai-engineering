import { cpSync, existsSync, rmSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = dirname(dirname(fileURLToPath(import.meta.url)))
const dist = join(root, 'dist')
const target = join(root, '..', 'src', 'main', 'resources', 'static')

if (!existsSync(dist)) {
  console.error('dist 不存在，先执行 npm run build')
  process.exit(1)
}
rmSync(target, { recursive: true, force: true })
cpSync(dist, target, { recursive: true })
console.log(`前端产物已拷贝: ${dist} -> ${target}`)
console.log('mvn spring-boot:run 后访问 http://localhost:8000/')
