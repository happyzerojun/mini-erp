import { Component, type ReactNode } from 'react'

/** 화면 청크를 받지 못했을 때(오프라인, 배포 직후 해시 변경) 전체가 하얗게 사라지지 않게 한다. */
export class ErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() {
    if (this.state.failed && !(typeof localStorage !== 'undefined' && localStorage.getItem('noBoundary') === '1')) {
      return <div role="alert" className="error"><p>화면을 불러오지 못했다. 연결을 확인한 뒤 다시 시도한다.</p><button onClick={() => location.reload()}>다시 불러오기</button></div>
    }
    if (this.state.failed) throw new Error('noBoundary 실험: 경계를 끈 상태')
    return this.props.children
  }
}
